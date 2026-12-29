package io.claimbuoy.ledger;

import static io.claimbuoy.ledger.Payments.adjustment;
import static io.claimbuoy.ledger.Payments.claim;
import static io.claimbuoy.ledger.Payments.gv01;
import static io.claimbuoy.ledger.Payments.line;
import static io.claimbuoy.ledger.Payments.pcn;
import static io.claimbuoy.ledger.Payments.sums;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.adapter.in.schedule.PostingRetries;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.Reason;
import io.claimbuoy.ledger.domain.posting.WayOut;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import java.util.stream.Stream;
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
class ExceptionIT {

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String NOTE = "The payer told us on the phone";
  private static final Set<String> WAIT_FOR_LATER_FEATURES =
      Set.of("PRIOR_PAYER", "PROVIDER_LEVEL");

  @LocalServerPort private int port;
  @Autowired private Payments payments;
  @Autowired private PostingRetries retries;
  @Autowired private RoundTrips trips;

  private Books books;
  private String poster;

  @BeforeEach
  void open() {
    books = payments.open();
    poster = SignedTokens.LOCAL.person(books.tenant, UUID.randomUUID(), "POSTER");
  }

  @Test
  void everyReasonHasAnAction() {
    List<String> gaps = new ArrayList<>();
    for (Reason reason : Reason.values()) {
      for (long paid : new long[] {8_000, 0, -8_000}) {
        Set<WayOut> ways = WayOut.of(reason, paid, paid < 0, reason != Reason.CLAIM_NOT_FOUND);
        boolean isSolvable =
            ways.stream().anyMatch(way -> way != WayOut.RETRY || reason == Reason.UNMAPPED_CODE);
        if (!isSolvable) {
          gaps.add(reason + " " + Long.signum(paid));
        }
      }
    }

    assertThat(gaps)
        .containsExactlyInAnyOrderElementsOf(
            WAIT_FOR_LATER_FEATURES.stream()
                .flatMap(reason -> Stream.of(1, 0, -1).map(sign -> reason + " " + sign))
                .toList());
  }

  @Test
  void solveMovesUnappliedToZero() {
    payments.claims(books, 1, 15_000);
    PaidClaim strange =
        claim(
            pcn(1),
            "1",
            line(
                1,
                15_000,
                8_000,
                adjustment("CO", "ZZ099", 5_000),
                adjustment("PR", "ZZ003", 2_000)));
    UUID remittance = parked(strange);
    String id = only();
    JsonNode before = get("posting-exceptions/" + id);
    assertThat(texts(before.path("actions"))).containsExactly("RETRY");
    assertThat(before.path("file").path("paidCents").asLong()).isEqualTo(8_000);
    assertThat(before.path("claim").path("lines").path(0).path("openCents").asLong())
        .isEqualTo(15_000);

    JsonNode still = solved(id, Map.of("action", "RETRY"));
    assertThat(still.path("exception").path("state").asString()).isEqualTo("OPEN");
    assertThat(sums(books)).containsExactly("1020 8000", "2100 -8000");

    payments.role(books, "PROVIDER", "ZZ099", "CONTRACTUAL");
    JsonNode after = solved(id, Map.of("action", "RETRY"));

    assertThat(after.path("exception").path("solution").asString()).isEqualTo("RETRIED");
    assertThat(after.path("actions")).isEmpty();
    assertThat(sums(books))
        .containsExactly("1020 8000", "1100 -15000", "1200 2000", "2100 0", "4100 5000");
    assertThat(books.balances()).contains("1100 0", "1200 2000", "2100 0");
    assertThat(Payments.state(books, remittance)).isEqualTo("POSTED");
    assertThat(books.rows("select posted || ' ' || parked from remit_posting"))
        .containsExactly("1 0");
    assertThat(told())
        .singleElement()
        .satisfies(one -> assertThat(EventContract.faults("cb.ledger.money.v1", one)).isEmpty())
        .asString()
        .contains("\"openCents\": 0", "\"allowedCents\": 10000");
    assertThat(
            books.rows(
                "select detail::text from audit_log where action = 'EXCEPTION_SOLVED' order by seq"))
        .hasSize(2)
        .last()
        .asString()
        .contains("RETRIED", "UNMAPPED_CODE");
    assertThat(books.difference()).isZero();
  }

  @Test
  void acceptOverpaymentBooksOnlyThePayment() {
    payments.claims(books, 1, 15_000);
    payments.untilSettled(books, payments.stage(books, List.of(gv01(1))), State.POSTED);
    parked(gv01(1));
    String id = only();
    assertThat(texts(get("posting-exceptions/" + id).path("actions")))
        .containsExactly("RETRY", "ACCEPT_OVERPAYMENT", "POST_BY_HAND");

    solved(id, Map.of("action", "ACCEPT_OVERPAYMENT"));

    assertThat(sums(books))
        .containsExactly("1020 16000", "1100 -23000", "1200 2000", "2100 0", "4100 5000");
    assertThat(books.balances()).contains("1100 -8000", "1200 2000", "2100 0");
    assertThat(told())
        .last()
        .asString()
        .contains(
            "\"paidCents\": 16000",
            "\"contractCents\": 5000",
            "\"patientCents\": 2000",
            "\"openCents\": -8000");
  }

  @Test
  void aClaimIsChosenAndStaysChosen() {
    payments.claims(books, 2, 15_000);
    PaidClaim typo =
        claim(
            "PCM2",
            "1",
            line(
                1,
                15_000,
                8_000,
                adjustment("CO", "ZZ099", 5_000),
                adjustment("PR", "ZZ003", 2_000)));
    parked(typo);
    String id = only();
    JsonNode same = get("posting-exceptions/" + id + "/claims").path("items");
    assertThat(same).hasSize(2);
    JsonNode found = get("posting-exceptions/" + id + "/claims?number=PCN2").path("items");
    assertThat(found).hasSize(1);
    assertThat(found.path(0).path("openCents").asLong()).isEqualTo(15_000);
    String wanted = found.path(0).path("id").asString();

    assertThat(solve(id, Map.of("action", "CHOOSE_CLAIM")).pointers()).containsExactly("#/claimId");
    assertThat(solve(id, Map.of("action", "CHOOSE_CLAIM", "claimId", UUID.randomUUID())).pointers())
        .containsExactly("#/claimId");
    JsonNode still = solved(id, Map.of("action", "CHOOSE_CLAIM", "claimId", wanted));
    assertThat(still.path("exception").path("reason").asString()).isEqualTo("UNMAPPED_CODE");
    assertThat(texts(still.path("exception").path("codes"))).containsExactly("CO ZZ099");
    assertThat(still.path("claim").path("id").asString()).isEqualTo(wanted);

    payments.role(books, "PROVIDER", "ZZ099", "CONTRACTUAL");
    solved(id, Map.of("action", "RETRY"));

    assertThat(books.rows("select claim_id || ' ' || state from remit_claim_posting"))
        .containsExactly(wanted + " POSTED");
    assertThat(books.balances()).contains("1100 0", "1100 15000", "2100 0");
  }

  @Test
  void linesAreChosen() {
    payments.claims(books, 1, 15_000, 9_000);
    PaidClaim renamed =
        claim(
            pcn(1),
            "1",
            line(8, 15_000, 10_000, adjustment("CO", "ZZ001", 5_000)),
            line(9, 9_000, 6_000, adjustment("CO", "ZZ001", 3_000)));
    parked(renamed);
    String id = only();
    JsonNode shown = get("posting-exceptions/" + id);
    assertThat(texts(shown.path("actions")))
        .containsExactly("CHOOSE_LINES", "RETRY", "POST_BY_HAND");
    String first = shown.path("claim").path("lines").path(0).path("id").asString();
    String second = shown.path("claim").path("lines").path(1).path("id").asString();

    assertThat(solve(id, choose(first)).pointers()).containsExactly("#/lines");
    assertThat(solve(id, choose(first, first)).pointers()).containsExactly("#/lines/1/claimLineId");
    assertThat(solved(id, choose(second, first)).path("exception").path("reason").asString())
        .isEqualTo("CHARGE_DIFFERS");
  }

  @Test
  void theRightLinesSolveIt() {
    payments.claims(books, 1, 15_000, 9_000);
    parked(
        claim(
            pcn(1),
            "1",
            line(8, 15_000, 10_000, adjustment("CO", "ZZ001", 5_000)),
            line(9, 9_000, 6_000, adjustment("CO", "ZZ001", 3_000))));
    String id = only();
    JsonNode lines = get("posting-exceptions/" + id).path("claim").path("lines");

    solved(id, choose(lines.path(0).path("id").asString(), lines.path(1).path("id").asString()));

    assertThat(sums(books)).containsExactly("1020 16000", "1100 -24000", "2100 0", "4100 8000");
  }

  private static Map<String, Object> choose(String... lines) {
    List<Map<String, Object>> choices = new ArrayList<>();
    for (String line : lines) {
      choices.add(Map.of("claimLineId", line, "fileLine", choices.size() + 1));
    }
    return Map.of("action", "CHOOSE_LINES", "lines", choices);
  }

  @Test
  void byHandIsCheckedAndKept() {
    payments.claims(books, 1, 15_000);
    parked(
        claim(
            pcn(1),
            "1",
            line(
                1,
                15_000,
                7_500,
                adjustment("CO", "ZZ001", 5_000),
                adjustment("PR", "ZZ003", 2_000))));
    String id = only();
    JsonNode line = get("posting-exceptions/" + id).path("claim").path("lines").path(0);
    assertThat(line.path("file").path("contractCents").asLong()).isEqualTo(5_000);
    String of = line.path("id").asString();

    assertThat(solve(id, byHand(of, 7_500, 5_500, 2_000, NOTE)).status()).isEqualTo(202);
    assertThat(
            books.rows("select kind || ' ' || amount_cents || ' ' || state from approval_request"))
        .containsExactly("POST_BY_HAND 500 OPEN");
    assertThat(solve(id, byHand(of, 7_500, 5_000, 2_000, "short")).pointers())
        .containsExactly("#/note");
    assertThat(solve(id, byHand(of, 7_499, 5_000, 2_000, NOTE)).pointers())
        .containsExactly("#/lines/0/paidCents");
    assertThat(solve(id, byHand(of, Long.MAX_VALUE, 5_000, 2_000, NOTE)).status()).isEqualTo(422);
    assertThat(sums(books)).containsExactly("1020 7500", "2100 -7500");
    solved(id, byHand(of, 7_500, 5_000, 2_000, NOTE));

    assertThat(sums(books))
        .containsExactly("1020 7500", "1100 -14500", "1200 2000", "2100 0", "4100 5000");
    assertThat(
            books.rows(
                """
                select concat_ws(' ', solution, detail ->> 'note',
                                 detail -> 'typed' -> 0 ->> 'contractCents',
                                 detail -> 'file' -> 0 ->> 'contractCents',
                                 (solved_by is not null)::text)
                  from posting_exception
                """))
        .containsExactly("POSTED_BY_HAND " + NOTE + " 5000 5000 true");
    assertThat(books.rows("select detail::text from audit_log where action = 'EXCEPTION_SOLVED'"))
        .singleElement()
        .asString()
        .contains("line 1: paid 7500, contract 5000, government 0, patient 2000")
        .doesNotContain(NOTE);
  }

  private static Map<String, Object> byHand(
      String line, long paid, long contract, long patient, String note) {
    return Map.of(
        "action",
        "POST_BY_HAND",
        "note",
        note,
        "lines",
        List.of(
            Map.of(
                "claimLineId",
                line,
                "paidCents",
                paid,
                "contractCents",
                contract,
                "patientCents",
                patient)));
  }

  @Test
  void dismissNeedsZero() {
    payments.claims(books, 1, 15_000);
    Map<String, Object> dismiss = Map.of("action", "DISMISS", "note", NOTE);
    PaidClaim cent = claim("ZZ1", "1", line(1, 15_000, 1, adjustment("CO", "ZZ001", 14_999)));
    PaidClaim unmapped = claim(pcn(1), "1", line(1, 15_000, 0, adjustment("CO", "ZZ099", 15_000)));
    PaidClaim nothing = claim("ZZ2", "4", line(1, 15_000, 0, adjustment("CO", "ZZ010", 15_000)));
    UUID remittance = parked(cent, unmapped, nothing);
    List<String> ids =
        books.rows(
            """
            select problem.id::text from posting_exception problem
              join remit_claim_posting claim on claim.id = remit_claim_posting_id
             order by position
            """);

    assertThat(solve(ids.get(0), dismiss).problem()).isEqualTo("action-not-offered");
    assertThat(solve(ids.get(1), dismiss).problem()).isEqualTo("action-not-offered");
    assertThat(solve(ids.get(2), Map.of("action", "DISMISS")).pointers()).containsExactly("#/note");
    assertThat(solved(ids.get(2), dismiss).path("exception").path("solution").asString())
        .isEqualTo("DISMISSED");
    assertThat(solve(ids.get(2), dismiss).problem()).isEqualTo("exception-solved");

    assertThat(sums(books)).containsExactly("1020 1", "2100 -1");
    assertThat(Payments.state(books, remittance)).isEqualTo("POSTED_WITH_EXCEPTIONS");
  }

  @Test
  void twoPeopleSolveItOnce() {
    payments.claims(books, 1, 15_000);
    parked(
        claim(
            pcn(1),
            "1",
            line(
                1,
                15_000,
                8_000,
                adjustment("CO", "ZZ099", 5_000),
                adjustment("PR", "ZZ003", 2_000))));
    payments.role(books, "PROVIDER", "ZZ099", "CONTRACTUAL");
    String id = only();

    List<CompletableFuture<Answer>> both =
        Stream.generate(
                () -> CompletableFuture.supplyAsync(() -> solve(id, Map.of("action", "RETRY"))))
            .limit(4)
            .toList();

    assertThat(both.stream().map(one -> one.join().status()))
        .containsExactlyInAnyOrder(200, 409, 409, 409);
    assertThat(books.balances()).contains("1100 0", "2100 0");
  }

  @Test
  void theLastTwoExceptionsOfAFileSolvedTogetherFinishIt() {
    payments.claims(books, 2, 15_000);
    UUID remittance = parked(unmapped(1), unmapped(2));
    payments.role(books, "PROVIDER", "ZZ099", "CONTRACTUAL");

    List<Integer> answers =
        books.rows("select id::text from posting_exception").stream()
            .map(
                id ->
                    CompletableFuture.supplyAsync(
                        () -> solve(id, Map.of("action", "RETRY")).status()))
            .toList()
            .stream()
            .map(CompletableFuture::join)
            .toList();

    assertThat(answers).containsExactly(200, 200);
    assertThat(Payments.state(books, remittance)).isEqualTo("POSTED");
  }

  private static PaidClaim unmapped(int number) {
    return claim(
        pcn(number),
        "1",
        line(1, 15_000, 8_000, adjustment("CO", "ZZ099", 5_000), adjustment("PR", "ZZ003", 2_000)));
  }

  @Test
  void aClaimThatArrivesLaterIsPostedByItself() {
    UUID remittance = parked(gv01(1), gv01(1), gv01(2));
    assertThat(get("posting-exceptions?practiceId=" + books.practice).toString())
        .contains("retriedUntil");
    retry();
    assertThat(sums(books)).containsExactly("1020 24000", "2100 -24000");

    payments.claims(books, 1, 15_000);
    retry();

    assertThat(Payments.reasons(books))
        .containsExactly(
            "ALREADY_DECIDED 8000 []", "CLAIM_NOT_FOUND 8000 []", "CLAIM_NOT_FOUND 8000 []");
    assertThat(
            books.rows(
                "select solution || ' ' || (solved_by is null) from posting_exception"
                    + " where state = 'SOLVED'"))
        .containsExactly("RETRIED true");
    assertThat(books.balances()).contains("1100 0", "2100 -16000");
    assertThat(Payments.state(books, remittance)).isEqualTo("POSTED_WITH_EXCEPTIONS");
  }

  @Test
  void afterAnHourItWaitsForAPerson() {
    parked(gv01(1));
    books.change("update posting_exception set created_at = now() - interval '61 minutes'");
    payments.claims(books, 1, 15_000);

    retry();

    assertThat(sums(books)).containsExactly("1020 8000", "2100 -8000");
    JsonNode shown = get("posting-exceptions/" + only());
    assertThat(shown.path("exception").has("retriedUntil")).isFalse();
    solved(only(), Map.of("action", "RETRY"));
    assertThat(books.balances()).contains("1100 0", "2100 0");
  }

  private void retry() {
    TenantContext.run(TenantScope.wholeTenant(books.tenant), retries::retry);
  }

  @Test
  void theListIsGroupedAndPaged() {
    payments.claims(books, 1, 15_000);
    parked(unmapped(1), gv01(7), gv01(8), gv01(9));
    String all = "posting-exceptions?practiceId=" + books.practice;

    JsonNode first = get(all + "&reason=CLAIM_NOT_FOUND&limit=2");
    JsonNode second =
        get(all + "&reason=CLAIM_NOT_FOUND&limit=2&cursor=" + first.path("next").asString());

    assertThat(
            first
                .path("groups")
                .valueStream()
                .map(
                    one ->
                        one.path("reason").asString()
                            + " "
                            + one.path("count").asLong()
                            + " "
                            + one.path("cents").asLong()))
        .containsExactlyInAnyOrder("CLAIM_NOT_FOUND 3 24000", "UNMAPPED_CODE 1 8000");
    assertThat(
            Stream.of(first, second)
                .flatMap(page -> page.path("items").valueStream())
                .map(row -> row.path("number").asString()))
        .containsExactlyInAnyOrder("PCN7", "PCN8", "PCN9");
    assertThat(second.has("next")).isFalse();
    assertThat(send(request(all + "&cursor=bm90LWEtcGxhY2U").GET()).problem())
        .isEqualTo("cursor-invalid");
    assertThat(send(request(all + "&reason=").GET()).status()).isEqualTo(400);
    assertThat(solve(only(), Map.of()).pointers()).containsExactly("#/action");
  }

  @Test
  void anotherCompanySeesAndSolvesNothing() {
    parked(gv01(1));
    String id = only();
    poster = SignedTokens.LOCAL.person(UUID.randomUUID(), UUID.randomUUID(), "POSTER");

    assertThat(send(request("posting-exceptions/" + id).GET()).status()).isEqualTo(404);
    assertThat(solve(id, Map.of("action", "RETRY")).status()).isEqualTo(404);
  }

  @Test
  void manyLinesAndManyRowsAskAsOftenAsOne() {
    payments.claims(books, 50, 15_000);
    parked(unmapped(1));
    payments.role(books, "PROVIDER", "ZZ099", "CONTRACTUAL");
    String all = "posting-exceptions?limit=100&practiceId=" + books.practice;
    int one = trips.during(() -> get(all));
    String first = only();
    int solvedOne = trips.during(() -> solved(first, Map.of("action", "RETRY")));
    books.change("update role_map_ref set reason_code = 'ZZ098' where reason_code = 'ZZ099'");
    parked(IntStream.rangeClosed(2, 50).mapToObj(ExceptionIT::unmapped).toArray(PaidClaim[]::new));
    payments.role(books, "PROVIDER", "ZZ099", "CONTRACTUAL");

    assertThat(trips.during(() -> get(all))).as("%s", trips.seen()).isEqualTo(one);
    String next =
        books
            .rows("select id::text from posting_exception where state = 'OPEN' limit 1")
            .getFirst();
    int solvedNext = trips.during(() -> solved(next, Map.of("action", "RETRY")));
    assertThat(solvedNext).as("%s", trips.seen()).isEqualTo(solvedOne);
  }

  @Test
  void retryingManyClaimsAsksAsOftenAsOne() {
    parked(gv01(1));
    payments.claims(books, 1, 15_000);
    int one = trips.during(this::retry);
    Books others = payments.open();
    books = others;
    parked(IntStream.rangeClosed(1, 50).mapToObj(Payments::gv01).toArray(PaidClaim[]::new));
    payments.claims(books, 50, 15_000);

    assertThat(trips.during(this::retry)).as("%s", trips.seen()).isEqualTo(one);
    assertThat(books.rows("select posted || ' ' || parked from remit_posting"))
        .containsExactly("50 0");
  }

  private UUID parked(PaidClaim... claims) {
    UUID remittance = payments.stage(books, Arrays.asList(claims));
    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);
    return remittance;
  }

  private String only() {
    return books
        .rows("select id::text from posting_exception order by created_at desc limit 1")
        .getFirst();
  }

  private List<String> told() {
    return books.rows("select payload::text from outbox where type = 'ClaimPosted' order by seq");
  }

  private static List<String> texts(JsonNode list) {
    return list.valueStream().map(JsonNode::asString).toList();
  }

  private record Answer(int status, JsonNode body) {
    String problem() {
      return body.path("type").asString().replace("urn:claimbuoy:problem:", "");
    }

    List<String> pointers() {
      return body.path("errors").findValuesAsString("pointer");
    }
  }

  private JsonNode get(String path) {
    Answer answer = send(request(path).GET());
    assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
    return answer.body();
  }

  private JsonNode solved(String id, Map<String, Object> ask) {
    Answer answer = solve(id, ask);
    assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
    return answer.body();
  }

  private Answer solve(String id, Map<String, Object> ask) {
    return send(
        request("posting-exceptions/" + id + "/solve")
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(JsonMapper.shared().writeValueAsString(ask))));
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
