package io.claimbuoy.ledger;

import static io.claimbuoy.ledger.Payments.adjustment;
import static io.claimbuoy.ledger.Payments.back;
import static io.claimbuoy.ledger.Payments.claim;
import static io.claimbuoy.ledger.Payments.gv01;
import static io.claimbuoy.ledger.Payments.line;
import static io.claimbuoy.ledger.Payments.pcn;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.testkit.RoundTrips;
import io.claimbuoy.testkit.SignedTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
class ApprovalIT {

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String NOTE = "The payer told us on the phone";

  private record Answer(int status, JsonNode body) {
    String problem() {
      return body.path("type").asString().replace("urn:claimbuoy:problem:", "");
    }
  }

  @LocalServerPort private int port;
  @Autowired private Payments payments;
  @Autowired private RoundTrips trips;

  private Books books;
  private String di;
  private String another;
  private String eve;
  private String fin;

  @BeforeEach
  void open() {
    books = payments.open();
    di = SignedTokens.LOCAL.person(books.tenant, UUID.randomUUID(), "POSTER", "BILLING_MANAGER");
    another = SignedTokens.LOCAL.person(books.tenant, UUID.randomUUID(), "POSTER");
    eve = SignedTokens.LOCAL.person(books.tenant, UUID.randomUUID(), "BILLING_MANAGER");
    fin = SignedTokens.LOCAL.person(books.tenant, UUID.randomUUID(), "FINANCE_MANAGER");
  }

  private Answer get(String who, String path) {
    return send(request(who, path).GET());
  }

  private Answer post(String who, String path, Map<String, ?> body) {
    return send(
        request(who, path)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(JsonMapper.shared().writeValueAsString(body))));
  }

  private HttpRequest.Builder request(String who, String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/ledger/v1/" + path))
        .header("Authorization", "Bearer " + who);
  }

  private static Answer send(HttpRequest.Builder request) {
    try {
      HttpResponse<String> answer = HTTP.send(request.build(), BodyHandlers.ofString());
      return new Answer(
          answer.statusCode(),
          JsonMapper.shared().readTree(answer.body().isEmpty() ? "{}" : answer.body()));
    } catch (java.io.IOException broken) {
      throw new IllegalStateException(broken);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }

  private String of(String path) {
    return path + "?practiceId=" + books.practice;
  }

  private String only(String table) {
    return books.rows("select id::text from " + table).getFirst();
  }

  private List<String> totals() {
    return books.rows(
        """
        select account_code || ' ' || sum(balance_cents) from account_balance
         where account_code not in (4000, 2310)
         group by account_code order by account_code
        """);
  }

  private String gv18(long contract) {
    payments.claims(books, 1, 15_000);
    payments.posted(
        books,
        0,
        List.of(
            claim(
                pcn(1),
                "1",
                line(
                    1,
                    15_000,
                    7_500,
                    adjustment("CO", "ZZ001", 5_000),
                    adjustment("PR", "ZZ003", 2_000)))));
    String id = only("posting_exception");
    Answer asked =
        post(
            di,
            "posting-exceptions/" + id + "/solve",
            Map.of(
                "action",
                "POST_BY_HAND",
                "note",
                NOTE,
                "lines",
                List.of(
                    Map.of(
                        "claimLineId",
                        only("(select claim_line_id as id from claim_line_ref) line"),
                        "paidCents",
                        7_500,
                        "contractCents",
                        contract,
                        "governmentCents",
                        0,
                        "patientCents",
                        2_000))));
    assertThat(asked.status()).as("%s", asked.body()).isEqualTo(202);
    assertThat(asked.body().path("request").path("amountCents").asLong())
        .isEqualTo(contract - 5_000);
    assertThat(asked.body().path("exception").path("state").asString()).isEqualTo("OPEN");
    assertThat(totals()).contains("2100 -7500");
    return asked.body().path("request").path("id").asString();
  }

  @Test
  void whatIsGivenUpAboveTheFileNeedsASecondPerson() {
    String request = gv18(5_500);
    assertThat(
            get(di, "posting-exceptions/" + only("posting_exception"))
                .body()
                .path("request")
                .path("mine")
                .asBoolean())
        .isTrue();

    assertThat(post(di, "approval-requests/" + request + "/approve", Map.of()).problem())
        .isEqualTo("same-person");
    assertThat(post(another, "approval-requests/" + request + "/approve", Map.of()).problem())
        .isEqualTo("access-denied");
    Answer done = post(eve, "approval-requests/" + request + "/approve", Map.of("note", "Seen it"));

    assertThat(done.status()).as("%s", done.body()).isEqualTo(200);
    assertThat(done.body().path("state").asString()).isEqualTo("APPROVED");
    assertThat(totals()).containsExactly("1020 7500", "1100 0", "1200 2000", "2100 0", "4100 5500");
    assertThat(books.rows("select state || ' ' || solution from posting_exception"))
        .containsExactly("SOLVED POSTED_BY_HAND");
  }

  @Test
  void aRequestIsListedForWhoMayDecide() {
    gv18(5_500);

    JsonNode forEve = get(eve, of("approval-requests")).body().path("items").path(0);
    assertThat(forEve.path("mayDecide").asBoolean()).isTrue();
    assertThat(forEve.path("mine").asBoolean()).isFalse();
    assertThat(forEve.path("kind").asString()).isEqualTo("POST_BY_HAND");
    assertThat(forEve.path("trace").asString()).isEqualTo("ZZTRACE");
    assertThat(forEve.path("number").asString()).isEqualTo("PCN1");
    JsonNode forDi = get(di, of("approval-requests")).body().path("items").path(0);
    assertThat(forDi.path("mayDecide").asBoolean()).isFalse();
    assertThat(forDi.path("mine").asBoolean()).isTrue();
  }

  private String takeback(long cents) {
    payments.posted(
        books,
        0,
        List.of(
            claim(
                "ZZNOBODY",
                "22",
                line(1, -90_000, -cents, adjustment("CO", "ZZ001", cents - 90_000)))),
        new ProviderEntry(
            UUID.randomUUID(), UUID.randomUUID(), books.practice, books.payer, "FB", null, -cents));
    Answer asked =
        post(
            di,
            "posting-exceptions/" + only("posting_exception") + "/solve",
            Map.of("action", "ACCEPT_TAKEBACK", "note", NOTE));
    assertThat(asked.status()).as("%s", asked.body()).isEqualTo(202);
    return asked.body().path("request").path("id").asString();
  }

  @Test
  void anUnknownTakebackIsAcceptedByTwo() {
    String request = takeback(8_000);
    assertThat(totals()).contains("2100 8000");

    assertThat(post(eve, "approval-requests/" + request + "/approve", Map.of()).status())
        .isEqualTo(200);

    assertThat(totals()).contains("2100 0", "5100 8000");
    assertThat(books.rows("select state || ' ' || solution from posting_exception"))
        .containsExactly("SOLVED TAKEBACK_ACCEPTED");
    assertThat(books.difference()).isZero();
  }

  @Test
  void aboveTheLimitOfTheBillingManagerFinanceDecides() {
    String request = takeback(50_001);

    assertThat(post(eve, "approval-requests/" + request + "/approve", Map.of()).problem())
        .isEqualTo("above-limit");
    assertThat(
            get(eve, of("approval-requests"))
                .body()
                .path("items")
                .path(0)
                .path("mayDecide")
                .asBoolean())
        .isFalse();
    assertThat(
            post(fin, "approval-requests/" + request + "/approve", Map.of())
                .body()
                .path("state")
                .asString())
        .isEqualTo("APPROVED");
    assertThat(totals()).contains("5100 50001");
  }

  private void heldTakeback() {
    PaidClaim takeback = back(gv01(1));
    payments.posted(
        books,
        1,
        List.of(
            new PaidClaim(
                takeback.pcn(),
                takeback.payerClaimNumber(),
                takeback.status(),
                takeback.chargeCents(),
                takeback.paidCents(),
                true,
                takeback.adjustments(),
                takeback.lines())),
        new ProviderEntry(
            UUID.randomUUID(), UUID.randomUUID(), books.practice, books.payer, "FB", null, -8_000));
    assertThat(books.rows("select reason from posting_exception")).containsExactly("HELD_BY_CHECK");
  }

  private List<String> waysOut() {
    return get(di, "posting-exceptions/" + only("posting_exception"))
        .body()
        .path("actions")
        .valueStream()
        .map(JsonNode::asString)
        .toList();
  }

  @Test
  void aHeldTakebackIsAcceptedOnlyWhenWeNeverPostedThePayment() {
    payments.claims(books, 1, 15_000);
    heldTakeback();
    assertThat(waysOut()).contains("ACCEPT_TAKEBACK");

    payments.posted(books, 0, List.of(gv01(1)));

    assertThat(books.rows("select state from posting_exception")).containsExactly("OPEN");
    assertThat(waysOut()).contains("RETRY").doesNotContain("ACCEPT_TAKEBACK");
  }

  @Test
  void upToItsLimitTheBillingManagerDecides() {
    assertThat(
            post(eve, "approval-requests/" + takeback(50_000) + "/approve", Map.of())
                .body()
                .path("state")
                .asString())
        .isEqualTo("APPROVED");
  }

  @Test
  void aSolvedExceptionMakesTheRequestStale() {
    String request = gv18(5_500);
    books.change(
        "update posting_exception set state = 'SOLVED', solved_at = now(), solution = 'RETRIED'");

    assertThat(
            post(eve, "approval-requests/" + request + "/approve", Map.of())
                .body()
                .path("state")
                .asString())
        .isEqualTo("STALE");
    assertThat(totals()).contains("2100 -7500");
  }

  @Test
  void aFileIsUnpostedByTwo() {
    payments.claims(books, 1, 15_000);
    UUID remittance = payments.posted(books, 0, List.of(gv01(1)));

    assertThat(post(di, "postings/" + remittance + "/unpost", Map.of("reason", "short")).status())
        .isEqualTo(422);
    Answer asked = post(di, "postings/" + remittance + "/unpost", Map.of("reason", NOTE));
    assertThat(asked.status()).as("%s", asked.body()).isEqualTo(202);
    String request = asked.body().path("id").asString();
    JsonNode forAnother = get(another, of("approval-requests")).body().path("items").path(0);
    assertThat(forAnother.path("kind").asString()).isEqualTo("UNPOST_FILE");
    assertThat(forAnother.path("mayDecide").asBoolean()).isFalse();
    assertThat(
            get(eve, of("approval-requests"))
                .body()
                .path("items")
                .path(0)
                .path("mayDecide")
                .asBoolean())
        .isTrue();
    assertThat(post(di, "approval-requests/" + request + "/approve", Map.of()).problem())
        .isEqualTo("same-person");
    assertThat(post(eve, "approval-requests/" + request + "/approve", Map.of()).status())
        .isEqualTo(200);

    payments.untilSettled(
        books, remittance, io.claimbuoy.ledger.application.PostingStore.State.UNPOSTED);
    assertThat(totals()).contains("1020 0", "1100 15000", "1200 0", "4100 0");
    assertThat(
            books.rows("select entity_id::text from audit_log where action = 'POSTING_UNPOSTED'"))
        .containsExactly(remittance.toString());
  }

  private List<String> roles() {
    return get(
            di,
            of("claim-postings") + "&claimId=" + only("(select claim_id as id from claim_ref) c"))
        .body()
        .path("items")
        .valueStream()
        .map(one -> one.path("role").asString() + " " + one.path("state").asString())
        .toList();
  }

  @Test
  void theHistoryOfAClaimKeepsItsPartsAfterAnUnpost() {
    payments.claims(books, 1, 15_000);
    payments.posted(books, 0, List.of(gv01(1)));
    UUID second =
        payments.posted(
            books,
            1,
            List.of(back(gv01(1)), Payments.corrected(1, 6_000, 4_000)),
            new ProviderEntry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                books.practice,
                books.payer,
                "FB",
                null,
                -2_000));
    assertThat(roles())
        .containsExactly("DECISION REVERSED", "REVERSAL POSTED", "CORRECTION POSTED");

    String request =
        post(di, "postings/" + second + "/unpost", Map.of("reason", NOTE))
            .body()
            .path("id")
            .asString();
    assertThat(post(eve, "approval-requests/" + request + "/approve", Map.of()).status())
        .isEqualTo(200);
    payments.untilSettled(
        books, second, io.claimbuoy.ledger.application.PostingStore.State.UNPOSTED);

    assertThat(roles())
        .containsExactly("DECISION POSTED", "REVERSAL UNPOSTED", "CORRECTION UNPOSTED");
  }

  @Test
  void aClaimIsUnpostedAtOnce() {
    payments.claims(books, 1, 15_000);
    payments.posted(books, 0, List.of(gv01(1)));
    String posting = only("remit_claim_posting");

    assertThat(post(di, "claim-postings/" + posting + "/unpost", Map.of("reason", NOTE)).status())
        .isEqualTo(204);

    assertThat(totals()).contains("1100 15000", "2100 -8000");
    assertThat(books.rows("select detail::text from audit_log where action = 'POSTING_UNPOSTED'"))
        .singleElement()
        .asString()
        .doesNotContain(NOTE);
  }

  @Test
  void aRequestOfOthersIsNotFound() {
    String request = gv18(5_500);
    String stranger =
        SignedTokens.LOCAL.person(UUID.randomUUID(), UUID.randomUUID(), "BILLING_MANAGER");

    assertThat(post(stranger, "approval-requests/" + request + "/approve", Map.of()).status())
        .isEqualTo(404);
  }

  @Test
  void aCollectedAmountIsLinkedToItsClaim() {
    payments.claims(books, 1, 15_000);
    payments.posted(books, 0, List.of(gv01(1)));
    payments.posted(
        books,
        1,
        List.of(back(gv01(1))),
        new ProviderEntry(
            UUID.randomUUID(), UUID.randomUUID(), books.practice, books.payer, "FB", null, -8_000));
    payments.posted(
        books,
        2,
        List.of(gv01(2)),
        new ProviderEntry(
            UUID.randomUUID(), UUID.randomUUID(), books.practice, books.payer, "WO", "ZZX", 4_000));
    JsonNode open = get(di, of("provider-adjustments") + "&state=OPEN").body().path("items");
    assertThat(open).hasSize(1);
    String entry = "provider-adjustments/" + open.path(0).path("id").asString();

    assertThat(post(di, entry + "/link", Map.of("payerClaimNumber", "NOBODY")).status())
        .isEqualTo(422);
    JsonNode linked = post(di, entry + "/link", Map.of("payerClaimNumber", "PAYER-PCN1")).body();

    assertThat(linked.path("state").asString()).as("%s", linked).isEqualTo("LINKED");
    assertThat(linked.path("number").asString()).isEqualTo("PCN1");
    assertThat(post(di, entry + "/link", Map.of("payerClaimNumber", "PAYER-PCN1")).problem())
        .isEqualTo("entry-changed");
  }

  @Test
  void anEntryThatNeedsAPersonIsReviewedOnce() {
    review(
        id ->
            assertThat(
                    post(di, "provider-adjustments/" + id + "/review", Map.of("note", NOTE))
                        .status())
                .isEqualTo(200));
    books = payments.open();
    open();
    review(
        id ->
            assertThat(
                    post(di, "tasks/" + only("ledger_task") + "/close", Map.of("note", NOTE))
                        .status())
                .isEqualTo(200));
    assertThat(post(di, "tasks/" + only("ledger_task") + "/close", Map.of("note", NOTE)).problem())
        .isEqualTo("task-closed");
  }

  private void review(java.util.function.Consumer<String> way) {
    payments.claims(books, 1, 15_000);
    payments.posted(
        books,
        0,
        List.of(gv01(1)),
        new ProviderEntry(
            UUID.randomUUID(), UUID.randomUUID(), books.practice, books.payer, "ZZ", null, 500));
    JsonNode task = get(di, of("tasks")).body().path("items").path(0);
    assertThat(task.path("kind").asString()).isEqualTo("PROVIDER_LEVEL_REVIEW");
    assertThat(task.path("payerName").isMissingNode() || !task.path("remittanceId").isMissingNode())
        .isTrue();

    way.accept(only("provider_adjustment"));

    assertThat(books.rows("select state from provider_adjustment")).containsExactly("DONE");
    assertThat(books.rows("select state || ' ' || note from ledger_task"))
        .containsExactly("DONE " + NOTE);
    assertThat(get(di, of("tasks")).body().path("items")).isEmpty();
  }

  @Test
  void theListsAskOnceForAnyNumberOfRows() {
    payments.claims(books, 1, 15_000);
    listed(1);
    int one = listed(1);
    int many = listed(50);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one);
  }

  private int listed(int rows) {
    books = payments.open();
    open();
    List<PaidClaim> none = List.of();
    UUID remittance = UUID.randomUUID();
    payments.posted(
        books,
        0,
        none,
        IntStream.range(0, rows)
            .mapToObj(
                at ->
                    new ProviderEntry(
                        UUID.randomUUID(),
                        remittance,
                        books.practice,
                        books.payer,
                        "ZZ",
                        "R" + at,
                        -500))
            .toArray(ProviderEntry[]::new));
    return trips.during(
        () -> {
          assertThat(get(di, of("tasks") + "&limit=100").body().path("items")).hasSize(rows);
          assertThat(get(di, of("provider-adjustments") + "&limit=100").body().path("items"))
              .hasSize(rows);
          get(eve, of("approval-requests"));
        });
  }
}
