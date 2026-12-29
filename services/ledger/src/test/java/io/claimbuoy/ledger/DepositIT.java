package io.claimbuoy.ledger;

import static io.claimbuoy.ledger.Payments.gv01;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.adapter.in.schedule.DepositMatching;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.RoundTrips;
import io.claimbuoy.testkit.SignedTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = LedgerServices.class)
@Import({Payments.class, RoundTrips.class})
class DepositIT {

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String WHY = "It is the payment of another payer";
  private static final String HEADER = "date,amount,reference\n";
  private static final String BANK =
      """
      select coalesce(sum(amount_cents), 0)::text from journal_line where account_code = 1010
      """;
  private static final String CLEARING =
      """
      select coalesce(sum(amount_cents), 0)::text from journal_line where account_code = 1020
      """;
  private static final LocalDate PAID = Payments.PAID_ON;

  @LocalServerPort private int port;
  @Autowired private Payments payments;
  @Autowired private DepositMatching matching;
  @Autowired private RoundTrips trips;

  private Books books;
  private String poster;

  @BeforeEach
  void open() {
    books = payments.open();
    poster = SignedTokens.LOCAL.person(books.tenant, UUID.randomUUID(), "POSTER");
  }

  @Test
  void matchUnmatchMatch() {
    UUID remittance = paid("ZZT1");

    JsonNode deposit = added(PAID, 8_000, "ZZT1");
    String id = deposit.path("id").asString();
    assertThat(deposit.path("state").asString()).isEqualTo("MATCHED");
    assertThat(deposit.path("posting").path("remittanceId").asString())
        .isEqualTo(remittance.toString());
    assertThat(books.rows(BANK)).containsExactly("8000");
    assertThat(books.rows(CLEARING)).containsExactly("0");

    JsonNode open = done(id, "unmatch", Map.of("reason", WHY));
    assertThat(open.path("state").asString()).isEqualTo("OPEN");
    assertThat(open.path("problem").asString()).isEqualTo("TAKEN_BACK");
    assertThat(books.rows(BANK)).containsExactly("0");
    assertThat(books.rows(CLEARING)).containsExactly("8000");
    assertThat(books.rows("select deposit_id::text from remit_posting")).containsOnlyNulls();

    match();
    assertThat(books.rows("select state || ' ' || attempt from deposit")).containsExactly("OPEN 2");

    done(id, "match", Map.of("remittanceId", remittance));
    assertThat(books.rows(BANK)).containsExactly("8000");
    assertThat(books.rows(CLEARING)).containsExactly("0");

    assertThat(
            books.rows(
                """
                select concat_ws(' ', kind, attempt, reason) from journal_entry
                 where source_type = 'DEPOSIT' order by id
                """))
        .containsExactly("DEPOSIT 1", "DEPOSIT_UNMATCH 1 " + WHY, "DEPOSIT 2");
    assertThat(books.rows("select action from audit_log where action like 'DEPOSIT%' order by seq"))
        .containsExactly("DEPOSIT_ADDED", "DEPOSIT_UNMATCHED", "DEPOSIT_MATCHED");
    assertThat(books.rows("select detail::text from audit_log where action = 'DEPOSIT_UNMATCHED'"))
        .singleElement()
        .asString()
        .doesNotContain(WHY);
    assertThat(told())
        .hasSize(2)
        .allSatisfy(
            event -> assertThat(EventContract.faults("cb.ledger.money.v1", event)).isEmpty());
    assertThat(books.difference()).isZero();
  }

  @Test
  void aDepositThatIsThereFirstFindsItsPaymentLater() {
    JsonNode early = added(PAID.minusDays(1), 8_000, "ZZT1");
    assertThat(early.path("problem").asString()).isEqualTo("NO_PAYMENT");
    paid("ZZT1");
    assertThat(list("state=OPEN").path(0).path("problem").asString()).isEqualTo("CHOICE");

    match();
    match();

    assertThat(list("state=OPEN")).isEmpty();
    assertThat(list("state=MATCHED")).hasSize(1);
    assertThat(books.rows(BANK)).containsExactly("8000");
  }

  @Test
  void onlyTheSameNumberAndAmountNearTheDayMatchAlone() {
    paid("ZZT1");
    paid("ZZT2", 2);

    assertThat(problem(added(PAID, 7_999, "ZZT1"))).isEqualTo("OTHER_AMOUNT");
    assertThat(problem(added(PAID.minusDays(20), 8_000, "ZZT1"))).isEqualTo("CHOICE");
    assertThat(problem(added(PAID, 8_000, "ZZT9"))).isEqualTo("NO_PAYMENT");
    assertThat(problem(added(PAID, 8_000, "zzt1"))).isEqualTo("NO_PAYMENT");
    added(PAID, 8_000, "ZZT1");
    assertThat(problem(added(PAID.minusDays(1), 8_000, "ZZT1"))).isEqualTo("HAS_DEPOSIT");
    assertThat(books.rows(BANK)).containsExactly("8000");
  }

  @Test
  void twoThatFitWaitForAPerson() {
    UUID first = paid("ZZT1");
    UUID second = paid("ZZT1", 2);
    JsonNode deposit = added(PAID, 8_000, "ZZT1");
    assertThat(problem(deposit)).isEqualTo("CHOICE");

    String id = deposit.path("id").asString();
    JsonNode candidates = get("deposits/" + id + "/postings").path("items");
    assertThat(candidates.valueStream().map(one -> one.path("remittanceId").asString()))
        .containsExactlyInAnyOrder(first.toString(), second.toString());
    JsonNode matched = done(id, "match", Map.of("remittanceId", second));
    assertThat(matched.path("posting").path("remittanceId").asString())
        .isEqualTo(second.toString());

    JsonNode other = added(PAID.minusDays(1), 8_000, "ZZT1");
    assertThat(other.path("posting").path("remittanceId").asString()).isEqualTo(first.toString());
  }

  @Test
  void aDepositIsUsedOnce() {
    UUID first = paid("ZZT1");
    UUID second = paid("ZZT2", 2);
    UUID third = paid("ZZT3", 3, 7_000);
    String id = added(PAID, 8_000, "ZZBANK").path("id").asString();
    UUID stranger = UUID.randomUUID();

    assertThat(send(id, "match", Map.of()).pointers()).containsExactly("#/remittanceId");
    assertThat(send(id, "match", Map.of("remittanceId", stranger)).pointers())
        .containsExactly("#/remittanceId");
    assertThat(send(id, "match", Map.of("remittanceId", third)).pointers())
        .containsExactly("#/remittanceId");
    List<Integer> answers =
        List.of(first, second).stream()
            .map(
                one ->
                    CompletableFuture.supplyAsync(
                        () -> send(id, "match", Map.of("remittanceId", one)).status()))
            .toList()
            .stream()
            .map(CompletableFuture::join)
            .toList();
    assertThat(answers).containsExactlyInAnyOrder(200, 409);
    assertThat(books.rows(BANK)).containsExactly("8000");

    String rest = added(PAID, 8_000, "ZZBANK2").path("id").asString();
    String taken =
        books
            .rows("select remittance_id::text from remit_posting where deposit_id is not null")
            .getFirst();
    assertThat(send(rest, "match", Map.of("remittanceId", taken)).pointers())
        .containsExactly("#/remittanceId");
    assertThat(send(rest, "unmatch", Map.of("reason", WHY)).problem()).isEqualTo("deposit-open");
    assertThat(send(id, "unmatch", Map.of("reason", "too short")).pointers())
        .containsExactly("#/reason");
    assertThat(send(stranger.toString(), "unmatch", Map.of("reason", WHY)).status()).isEqualTo(404);
  }

  @Test
  void aPaymentThatIsLeavingTakesNoDeposit() {
    UUID remittance = paid("ZZT1");
    books.change("update remit_posting set state = 'UNPOSTING', unpost_reason = 'Wrong file'");

    String id = added(PAID, 8_000, "ZZT1").path("id").asString();

    assertThat(send(id, "match", Map.of("remittanceId", remittance)).pointers())
        .containsExactly("#/remittanceId");
    assertThat(books.rows(BANK)).containsExactly("0");
  }

  @Test
  void whatIsNotADepositIsRefused() {
    assertThat(add(null, 0, "")).satisfies(this::allThree);
    assertThat(add(LocalDate.now().plusDays(2), 10_000_000_000L, "a\nb")).satisfies(this::allThree);
    assertThat(add(LocalDate.of(1980, 1, 1), 1, "ZZ1").pointers()).containsExactly("#/depositDate");
    added(PAID, 1, "ZZ1");
    assertThat(add(PAID, 1, "ZZ1").problem()).isEqualTo("deposit-known");
    poster = SignedTokens.LOCAL.person(UUID.randomUUID(), UUID.randomUUID(), "POSTER");
    assertThat(add(PAID, 1, "ZZ1").pointers()).containsExactly("#/practiceId");
  }

  private void allThree(Answer answer) {
    assertThat(answer.pointers()).containsExactly("#/depositDate", "#/cents", "#/reference");
  }

  @Test
  void aFileIsLoadedWhollyOrNotAtAll() {
    paid("ZZT1");
    JsonNode bad =
        loaded(
            HEADER
                + "2026-12-23,80.00,ZZT1\n"
                + "23.12.2026,80.00,ZZT2\n2026-12-23,-1,ZZT3\n2026-12-23,1.00,\n2026-12-23,1.00\n");
    assertThat(bad.path("added").asInt()).isZero();
    assertThat(bad.path("badRows").valueStream().map(row -> row.path("line").asInt()))
        .containsExactly(3, 4, 5, 6);
    assertThat(books.rows("select id::text from deposit")).isEmpty();
    assertThat(loaded("").path("badRows")).hasSize(1);
    assertThat(loaded("a,b\n").path("badRows")).hasSize(1);
    assertThat(loaded(HEADER).path("badRows")).hasSize(1);

    String good = HEADER + "2026-12-23,80.00,ZZT1\n2026-12-22,1234.5,ZZT2\n";
    assertThat(counts(loaded(good))).isEqualTo("2 2 0 1");
    assertThat(counts(loaded(good + "2026-12-22,1,ZZT3\n"))).isEqualTo("3 1 2 0");
    assertThat(books.rows("select reference || ' ' || amount_cents from deposit order by id"))
        .containsExactly("ZZT1 8000", "ZZT2 123450", "ZZT3 100");
    assertThat(books.rows(BANK)).containsExactly("8000");
  }

  private static String counts(JsonNode loaded) {
    return List.of("rows", "added", "known", "matched").stream()
        .map(name -> loaded.path(name).asString())
        .collect(Collectors.joining(" "));
  }

  @Test
  void aPaymentWithoutADepositIsLateAfterFourDays() {
    paid("ZZNEW");
    paid("ZZOLD", 2);
    paid("ZZNIL", 3, 0);
    books.change("update remit_posting set payment_date = current_date");
    books.change(
        """
        update remit_posting set payment_date = date '2026-01-02' where trace_no <> 'ZZNEW'
        """);

    JsonNode late = get("postings?late=true&practiceId=" + books.practice).path("items");

    assertThat(late.valueStream().map(one -> one.path("trace").asString()))
        .containsExactly("ZZOLD");
    assertThat(get("postings?practiceId=" + books.practice).path("items")).hasSize(3);
  }

  @Test
  void aPaymentSaysHowFarItIs() {
    UUID remittance = paid("ZZT1");
    added(PAID, 8_000, "ZZT1");

    JsonNode posting = get("postings/" + remittance);

    assertThat(posting.path("state").asString()).isEqualTo("POSTED");
    assertThat(posting.path("claimCount").asInt()).isEqualTo(1);
    assertThat(posting.path("staged").asInt()).isEqualTo(1);
    assertThat(posting.path("posted").asInt()).isEqualTo(1);
    assertThat(posting.path("depositDate").asString()).isEqualTo(PAID.toString());
    assertThat(send(request("postings/" + UUID.randomUUID()).GET()).status()).isEqualTo(404);
  }

  @Test
  void theListsArePaged() {
    IntStream.rangeClosed(1, 5).forEach(day -> added(PAID.minusDays(day), 100, "ZZ" + day));
    String all = "deposits?limit=2&practiceId=" + books.practice;
    JsonNode first = get(all);
    JsonNode second = get(all + "&cursor=" + first.path("next").asString());

    assertThat(first.path("items").valueStream().map(one -> one.path("reference").asString()))
        .containsExactly("ZZ1", "ZZ2");
    assertThat(second.path("items").valueStream().map(one -> one.path("reference").asString()))
        .containsExactly("ZZ3", "ZZ4");
    assertThat(send(request(all + "&cursor=AAAA").GET()).problem()).isEqualTo("cursor-invalid");
    assertThat(send(request(all + "&state=").GET()).status()).isEqualTo(400);
  }

  @Test
  void manyRowsAskAsOftenAsOne() {
    int one = trips.during(() -> loaded(file(1, 1)));
    paid("ZZM1");
    int matchedOne = trips.during(this::match);
    int listedOne = trips.during(() -> get("deposits?practiceId=" + books.practice));
    books = payments.open();
    poster = SignedTokens.LOCAL.person(books.tenant, UUID.randomUUID(), "POSTER");
    assertThat(trips.during(() -> loaded(file(1, 50)))).as("%s", trips.seen()).isEqualTo(one);
    payments.claims(books, 50, 15_000);
    List<UUID> all =
        IntStream.rangeClosed(1, 50)
            .mapToObj(at -> payments.stage(books, List.of(gv01(at))))
            .toList();
    all.forEach(remittance -> payments.untilSettled(books, remittance, State.POSTED));
    for (int at = 1; at <= 50; at++) {
      books.change(
          "update remit_posting set trace_no = 'ZZM%d' where remittance_id = '%s'"
              .formatted(at, all.get(at - 1)));
    }

    assertThat(trips.during(this::match)).as("%s", trips.seen()).isEqualTo(matchedOne);
    assertThat(books.rows("select count(*)::text from deposit where state = 'MATCHED'"))
        .containsExactly("50");
    assertThat(trips.during(() -> get("deposits?limit=50&practiceId=" + books.practice)))
        .as("%s", trips.seen())
        .isEqualTo(listedOne);
  }

  private static String file(int from, int to) {
    return IntStream.rangeClosed(from, to)
        .mapToObj(at -> "2026-12-23,80.00,ZZM" + at + "\n")
        .collect(Collectors.joining("", HEADER, ""));
  }

  private void match() {
    TenantContext.run(TenantScope.wholeTenant(books.tenant), matching::match);
  }

  private UUID paid(String trace) {
    return paid(trace, 1);
  }

  private UUID paid(String trace, int number) {
    return paid(trace, number, 8_000);
  }

  private UUID paid(String trace, int number, long cents) {
    if (number == 1) {
      payments.claims(books, 1, 15_000);
    }
    UUID remittance = payments.stage(books, List.of(gv01(number)));
    payments.untilSettled(
        books, remittance, number == 1 ? State.POSTED : State.POSTED_WITH_EXCEPTIONS);
    books.change(
        "update remit_posting set trace_no = '%s', total_cents = %d where remittance_id = '%s'"
            .formatted(trace, cents, remittance));
    return remittance;
  }

  private List<String> told() {
    return books.rows(
        "select payload::text from outbox where type = 'DepositMatched' order by seq");
  }

  private static String problem(JsonNode deposit) {
    return deposit.path("problem").asString();
  }

  private JsonNode list(String filter) {
    return get("deposits?practiceId=" + books.practice + "&" + filter).path("items");
  }

  private record Answer(int status, JsonNode body) {
    String problem() {
      return body.path("type").asString().replace("urn:claimbuoy:problem:", "");
    }

    List<String> pointers() {
      return body.path("errors").findValuesAsString("pointer");
    }
  }

  private JsonNode added(LocalDate day, long cents, String reference) {
    Answer answer = add(day, cents, reference);
    assertThat(answer.status()).as("%s", answer.body()).isEqualTo(201);
    return answer.body();
  }

  private Answer add(LocalDate day, long cents, String reference) {
    Map<String, Object> deposit =
        day == null
            ? Map.of("practiceId", books.practice, "cents", cents, "reference", reference)
            : Map.of(
                "practiceId",
                books.practice,
                "depositDate",
                day.toString(),
                "cents",
                cents,
                "reference",
                reference);
    return send(json("deposits", deposit));
  }

  private JsonNode loaded(String content) {
    Answer answer =
        send(
            request("deposits/imports?practiceId=" + books.practice)
                .header("Content-Type", "text/csv")
                .POST(BodyPublishers.ofString(content)));
    assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
    return answer.body();
  }

  private JsonNode done(String id, String step, Map<String, Object> body) {
    Answer answer = send(id, step, body);
    assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
    return answer.body();
  }

  private Answer send(String id, String step, Map<String, Object> body) {
    return send(json("deposits/" + id + "/" + step, body));
  }

  private JsonNode get(String path) {
    Answer answer = send(request(path).GET());
    assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
    return answer.body();
  }

  private HttpRequest.Builder json(String path, Map<String, Object> body) {
    return request(path)
        .header("Content-Type", "application/json")
        .POST(BodyPublishers.ofString(JsonMapper.shared().writeValueAsString(body)));
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/ledger/v1/" + path))
        .header("Authorization", "Bearer " + poster);
  }

  private static Answer send(HttpRequest.Builder request) {
    try {
      HttpResponse<String> answer = HTTP.send(request.build(), BodyHandlers.ofString());
      return new Answer(answer.statusCode(), JsonMapper.shared().readTree(answer.body()));
    } catch (java.io.IOException broken) {
      throw new IllegalStateException(broken);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }
}
