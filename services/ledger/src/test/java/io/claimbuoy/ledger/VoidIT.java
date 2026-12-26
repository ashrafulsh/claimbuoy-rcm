package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.ledger.application.Charges;
import io.claimbuoy.ledger.application.Charges.Voided;
import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.ChargedVisit;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.platform.messaging.MessageRefused;
import io.claimbuoy.testkit.SignedTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = LedgerServices.class)
class VoidIT {

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  @Autowired private Journal journal;
  @Autowired private Charges charges;

  private Books books;
  private ChargedVisit visit;
  private UUID line;

  @BeforeEach
  void postACharge() {
    books = new Books(database, transaction, journal);
    visit = books.visit(15_000);
    line = visit.lines().getFirst().id();
    books.postOne(visit.entry(Books.DAY));
  }

  @ParameterizedTest
  @CsvSource({
    "REMITTANCE, AR_INSURANCE, ERA_CLEARING",
    "PATIENT_PAYMENT, AR_INSURANCE, BANK",
    "TRANSFER, AR_INSURANCE, AR_PATIENT",
    "WRITE_OFF, AR_INSURANCE, WRITE_OFF"
  })
  void refusedWhenMoneyIsPosted(EntryKind kind, Account from, Account to) throws Exception {
    JournalEntry money = books.move(kind, line, from, to, 5_000, UUID.randomUUID());
    UUID posted = books.postOne(money);
    List<String> before = books.balances();

    JsonNode refused = ask(books.tenant, visit.encounter());
    assertThat(refused.path("allowed").asBoolean()).isFalse();
    assertThat(refused.path("standing").valueStream().map(JsonNode::asString))
        .containsExactly(kind.name());
    assertThatThrownBy(this::takeBack).isInstanceOf(MessageRefused.class);
    assertThat(books.balances()).isEqualTo(before);

    books.postOne(money.mirror(posted, EntryKind.UNPOST, Books.DAY));

    assertThat(ask(books.tenant, visit.encounter()).path("allowed").asBoolean()).isTrue();
    takeBack();
    assertThat(books.rows("select distinct balance_cents::text from account_balance"))
        .containsExactly("0");
  }

  @Test
  void moneyThatMovesFromOnePayerToAnotherStands() throws Exception {
    Account open = Account.AR_INSURANCE;
    books.postOne(books.move(EntryKind.TRANSFER, line, open, open, 9_000, null));
    assertThat(ask(books.tenant, visit.encounter()).path("allowed").asBoolean()).isTrue();

    books.postOne(
        books.move(EntryKind.TRANSFER, line, open, open, 15_000, null, UUID.randomUUID()));
    assertThat(ask(books.tenant, visit.encounter()).path("allowed").asBoolean()).isFalse();
  }

  @ParameterizedTest
  @CsvSource({
    "REMITTANCE, AR_INSURANCE, ERA_CLEARING, 1020 8000 1100 7000 4000 -15000",
    "PATIENT_PAYMENT, AR_PATIENT, BANK, 1010 8000 1100 15000 1200 -8000 4000 -15000"
  })
  void moneyArrivesAfterTheCheck(EntryKind kind, Account from, Account to, String left)
      throws Exception {
    assertThat(ask(books.tenant, visit.encounter()).path("allowed").asBoolean()).isTrue();
    CountDownLatch written = new CountDownLatch(1);
    CountDownLatch waiting = new CountDownLatch(1);
    JournalEntry payment = books.move(kind, line, from, to, 8_000, UUID.randomUUID());

    CompletableFuture<Void> money =
        CompletableFuture.runAsync(
            () ->
                books.inside(
                    () -> {
                      journal.post(List.of(payment));
                      written.countDown();
                      return waitFor(waiting);
                    }));
    assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();
    CompletableFuture<Void> back = CompletableFuture.runAsync(this::takeBack);
    assertThatThrownBy(() -> back.get(500, TimeUnit.MILLISECONDS))
        .isInstanceOf(TimeoutException.class);
    waiting.countDown();
    money.get(10, TimeUnit.SECONDS);

    assertThatThrownBy(() -> back.get(10, TimeUnit.SECONDS))
        .rootCause()
        .isInstanceOf(MessageRefused.class)
        .hasMessageContaining("Money stands");
    assertThat(String.join(" ", books.balances())).isEqualTo(left);
  }

  @Test
  void aVisitThatNobodyKnowsHasNothingInItsWay() throws Exception {
    assertThat(ask(books.tenant, UUID.randomUUID()).path("allowed").asBoolean()).isTrue();
  }

  @Test
  void aQuestionWithoutAVisitIsRefused() throws Exception {
    assertThat(send(books.tenant, "{\"encounterId\":\"\"}").path("status").asInt()).isEqualTo(422);
    assertThat(send(books.tenant, "{\"encounterId\":null}").path("status").asInt()).isEqualTo(422);
  }

  @Test
  void theMoneyOfAnotherTenantIsNotSeen() throws Exception {
    books.postOne(
        books.move(
            EntryKind.REMITTANCE, line, Account.AR_INSURANCE, Account.ERA_CLEARING, 8_000, null));

    assertThat(ask(UUID.randomUUID(), visit.encounter()).path("standing")).isEmpty();
    assertThat(ask(books.tenant, visit.encounter()).path("standing")).hasSize(1);
  }

  private static boolean waitFor(CountDownLatch latch) {
    try {
      return latch.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private void takeBack() {
    books.inside(
        () -> {
          charges.takeBack(
              List.of(
                  new Voided(
                      visit.encounter(), books.practice, Instant.parse("2026-12-26T18:00:00Z"))));
          return null;
        });
  }

  private JsonNode ask(UUID tenant, UUID encounter) throws Exception {
    return send(tenant, "{\"encounterId\":\"" + encounter + "\"}");
  }

  private JsonNode send(UUID tenant, String question) throws Exception {
    String answer =
        HTTP.send(
                HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/internal/v1/void-checks"))
                    .header("Authorization", "Bearer " + SignedTokens.LOCAL.service("billing"))
                    .header("X-CB-Tenant", tenant.toString())
                    .header("Content-Type", "application/json")
                    .POST(BodyPublishers.ofString(question))
                    .build(),
                BodyHandlers.ofString())
            .body();
    return JsonMapper.shared().readTree(answer);
  }
}
