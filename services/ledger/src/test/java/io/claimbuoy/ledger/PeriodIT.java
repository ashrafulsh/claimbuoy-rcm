package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.SignedTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = LedgerServices.class)
@Import(Payments.class)
class PeriodIT {

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final LocalDate NOVEMBER = LocalDate.of(2026, 11, 30);
  private static final String ENTRIES =
      "select concat_ws(' ', effective_on, original_date) from journal_entry order by id";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  @Autowired private Journal journal;
  @Autowired private Payments payments;

  private Books books;
  private String finance;

  @BeforeEach
  void open() {
    books = new Books(database, transaction, journal);
    finance = SignedTokens.LOCAL.person(books.tenant, UUID.randomUUID(), "FINANCE_MANAGER");
  }

  @Test
  void anEntryForAClosedMonthGetsTheNextOpenDay() {
    postOn(NOVEMBER);
    JsonNode closed = post(period("2026-11-01"), "close", "0", "").body();
    assertThat(closed.path("state").asString()).isEqualTo("CLOSED");

    postOn(NOVEMBER);

    assertThat(books.rows(ENTRIES)).containsExactly("2026-11-30", "2026-12-01 2026-11-30");
    assertThat(books.rows("select month || ' ' || state from fiscal_period order by month"))
        .containsExactly("2026-11-01 CLOSED", "2026-12-01 OPEN");

    Answer open = post(period("2026-11-01"), "reopen", "1", "{\"reason\":\"One file came late\"}");
    assertThat(open.body().path("reopenReason").asString()).isEqualTo("One file came late");
    postOn(NOVEMBER);

    assertThat(books.rows(ENTRIES)).last().isEqualTo("2026-11-30");
    List<String> events =
        books.rows(
            "select payload::text from outbox where type like 'Period%' order by created_at");
    assertThat(events).hasSize(2);
    assertThat(events)
        .allSatisfy(
            event -> assertThat(EventContract.faults("cb.ledger.money.v1", event)).isEmpty());
    assertThat(books.rows("select action from audit_log order by seq"))
        .containsExactly("PERIOD_CLOSED", "PERIOD_REOPENED");
  }

  @Test
  void aMonthIsClosedOnceAndOnlyWhenItIsOver() {
    postOn(NOVEMBER);
    postOn(LocalDate.of(2199, 1, 1));

    assertThat(post(period("2199-01-01"), "close", "0", "").problem()).isEqualTo("period-not-over");
    assertThat(post(period("2026-11-01"), "reopen", "0", "{\"reason\":\"x\"}").problem())
        .isEqualTo("period-open");
    assertThat(post(period("2026-11-01"), "close", "7", "").status()).isEqualTo(412);
    assertThat(post(period("2026-11-01"), "close", "0", "").status()).isEqualTo(200);
    assertThat(post(period("2026-11-01"), "close", "1", "").problem()).isEqualTo("period-closed");
    assertThat(post(period("2026-11-01"), "reopen", "1", "{\"reason\":\" \"}").status())
        .isEqualTo(422);
  }

  @Test
  void openExceptionBlocksClose() {
    LocalDate paid = LocalDate.of(2026, 10, 30);
    UUID remittance =
        payments.stage(books, paid, List.of(Payments.gv01(1), Payments.nothingPaid(2)));
    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);
    postOn(NOVEMBER);
    String october = period("2026-10-01");

    assertThat(post(october, "close", "0", "").problem()).isEqualTo("exceptions-open");
    assertThat(books.rows("select state || version from fiscal_period where month = '2026-10-01'"))
        .containsExactly("OPEN0");
    assertThat(post(period("2026-11-01"), "close", "0", "").status()).isEqualTo(200);
    solve("8000");
    assertThat(post(october, "close", "0", "").problem()).isEqualTo("exceptions-open");
    solve("0");
    assertThat(post(october, "close", "0", "").status()).isEqualTo(200);
  }

  private void solve(String cents) {
    books.change(
        """
        update posting_exception set state = 'SOLVED', solved_at = now(), solution = 'RETRIED'
         where amount_cents =
        """
            + cents);
  }

  @Test
  void everyReasonOfAReopeningIsKept() {
    postOn(NOVEMBER);
    String id = period("2026-11-01");
    post(id, "close", "0", "");
    assertThat(post(id, "reopen", "1", "{\"reason\":\"One\\r\\nApproved\"}").status())
        .isEqualTo(422);
    post(id, "reopen", "1", "{\"reason\":\"One file came late\"}");
    post(id, "close", "2", "");
    post(id, "reopen", "3", "{\"reason\":\"Another one\"}");

    assertThat(books.rows("select reason from period_reopening order by reopened_at"))
        .containsExactly("One file came late", "Another one");
    assertThatThrownBy(() -> books.change("update period_reopening set reason = 'x'"))
        .rootCause()
        .hasMessageContaining("permission denied");
  }

  @Test
  void daysFarOutsideTheCalendarAreRefused() {
    String far = "%2B999999999-01-01";
    String of = "?practiceId=" + books.practice;
    String mark = Page.of(List.of("+999999999-01-01", "x"), 1, day -> day).next();
    String place =
        Page.of(List.of("+999999999-01-01 " + UUID.randomUUID(), "x"), 1, one -> one).next();

    assertThat(send(request("entries" + of + "&from=" + far).GET()).status()).isEqualTo(422);
    assertThat(send(request("entries" + of + "&to=0001-01-01").GET()).status()).isEqualTo(200);
    assertThat(send(request("entries" + of + "&cursor=" + place).GET()).problem())
        .isEqualTo("cursor-invalid");
    assertThat(send(request("periods" + of + "&cursor=" + mark).GET()).problem())
        .isEqualTo("cursor-invalid");
  }

  @Test
  void aMonthOfAnotherTenantIsNotFound() {
    postOn(NOVEMBER);
    String id = period("2026-11-01");
    finance = SignedTokens.LOCAL.person(UUID.randomUUID(), UUID.randomUUID(), "FINANCE_MANAGER");

    assertThat(post(id, "close", "0", "").status()).isEqualTo(404);
  }

  @Test
  void theMonthsAreListedTheLatestFirst() {
    postOn(NOVEMBER);
    postOn(NOVEMBER.minusMonths(1));
    postOn(NOVEMBER.minusMonths(2));

    JsonNode first = get("periods?practiceId=" + books.practice + "&limit=2");
    JsonNode second =
        get(
            "periods?limit=2&practiceId="
                + books.practice
                + "&cursor="
                + first.path("next").asString());

    assertThat(first.path("items").valueStream().map(one -> one.path("month").asString()))
        .containsExactly("2026-11-01", "2026-10-01");
    assertThat(first.path("items").path(0).path("mayClose").asBoolean()).isTrue();
    assertThat(second.path("items").valueStream().map(one -> one.path("month").asString()))
        .containsExactly("2026-09-01");
    assertThat(second.has("next")).isFalse();
  }

  @Test
  void aMonthCannotCloseWhileAPostingRuns() throws Exception {
    postOn(NOVEMBER);
    String id = period("2026-11-01");
    CountDownLatch posted = new CountDownLatch(1);
    CountDownLatch finish = new CountDownLatch(1);
    CompletableFuture<Void> posting =
        CompletableFuture.runAsync(
            () ->
                books.inside(
                    () -> {
                      postOn(NOVEMBER);
                      posted.countDown();
                      return await(finish);
                    }));
    assertThat(posted.await(10, TimeUnit.SECONDS)).isTrue();

    CompletableFuture<Answer> closing =
        CompletableFuture.supplyAsync(() -> post(id, "close", "0", ""));
    assertThatThrownBy(() -> closing.get(500, TimeUnit.MILLISECONDS))
        .isInstanceOf(java.util.concurrent.TimeoutException.class);
    finish.countDown();
    posting.get(10, TimeUnit.SECONDS);

    assertThat(closing.get(10, TimeUnit.SECONDS).status()).isEqualTo(200);
    assertThat(books.rows(ENTRIES)).containsExactly("2026-11-30", "2026-11-30");
  }

  @Test
  void entriesAndBalancesAreRead() {
    var visit = books.visit(15_000, 2_500);
    UUID charge = books.postOne(visit.entry(NOVEMBER));
    books.postOne(books.charge(700));
    books.postOne(visit.entry(NOVEMBER).mirror(charge, EntryKind.CHARGE_VOID, Books.DAY));
    String of = "?practiceId=" + books.practice;

    JsonNode all = get("entries" + of);
    JsonNode one = get("entries" + of + "&encounterId=" + visit.encounter());
    JsonNode bank = get("entries" + of + "&account=BANK");
    JsonNode november = get("entries" + of + "&from=2026-11-01&to=2026-11-30&account=AR_INSURANCE");
    JsonNode full = get("entries/" + charge);

    assertThat(all.path("items")).hasSize(3);
    assertThat(
            one.path("items")
                .valueStream()
                .map(
                    row ->
                        row.path("kind").asString()
                            + " "
                            + row.path("debitCents").asLong()
                            + " "
                            + row.path("receivableCents").asLong()))
        .containsExactly("CHARGE_VOID 17500 -17500", "CHARGE 17500 17500");
    assertThat(bank.path("items")).isEmpty();
    assertThat(november.path("items")).hasSize(1);
    assertThat(full.path("encounterId").asString()).isEqualTo(visit.encounter().toString());
    assertThat(full.path("reversedByEntryId").asString()).isNotEmpty();
    assertThat(full.path("lines").valueStream().map(line -> line.path("cents").asLong()))
        .containsExactly(15_000L, 2_500L, -17_500L);

    JsonNode open = get("balances" + of + "&account=AR_INSURANCE");
    assertThat(open.path("items").valueStream().map(line -> line.path("cents").asLong()))
        .containsExactly(700L);
    assertThat(
            get("balances" + of + "&account=AR_INSURANCE&encounterId=" + visit.encounter())
                .path("items"))
        .isEmpty();
    assertThat(books.rows("select distinct action from audit_log"))
        .containsExactly("JOURNAL_VIEWED");
  }

  @Test
  void entriesAreReadInPages() {
    for (int day = 1; day <= 5; day++) {
      postOn(NOVEMBER.withDayOfMonth(day));
    }
    String of = "entries?limit=2&practiceId=" + books.practice;
    JsonNode first = get(of);
    JsonNode second = get(of + "&cursor=" + first.path("next").asString());
    JsonNode third = get(of + "&cursor=" + second.path("next").asString());

    assertThat(
            List.of(first, second, third).stream()
                .flatMap(page -> page.path("items").valueStream())
                .map(row -> row.path("effectiveOn").asString()))
        .containsExactly("2026-11-05", "2026-11-04", "2026-11-03", "2026-11-02", "2026-11-01");
    assertThat(third.has("next")).isFalse();
  }

  private void postOn(LocalDate day) {
    books.postOne(books.visit(100).entry(day));
  }

  private static boolean await(CountDownLatch latch) {
    try {
      return latch.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private String period(String month) {
    return books
        .rows("select id::text from fiscal_period where month = '" + month + "'")
        .getFirst();
  }

  private record Answer(int status, JsonNode body) {

    String problem() {
      return body.path("type").asString().replace("urn:claimbuoy:problem:", "");
    }
  }

  private JsonNode get(String path) {
    Answer answer = send(request(path).GET());
    assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
    return answer.body();
  }

  private Answer post(String period, String step, String version, String body) {
    return send(
        request("periods/" + period + "/" + step)
            .header("If-Match", "\"" + version + "\"")
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(body)));
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/ledger/v1/" + path))
        .header("Authorization", "Bearer " + finance);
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
