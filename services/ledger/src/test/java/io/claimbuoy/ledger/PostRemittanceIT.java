package io.claimbuoy.ledger;

import static io.claimbuoy.ledger.Payments.adjustment;
import static io.claimbuoy.ledger.Payments.broken;
import static io.claimbuoy.ledger.Payments.claim;
import static io.claimbuoy.ledger.Payments.gv01;
import static io.claimbuoy.ledger.Payments.line;
import static io.claimbuoy.ledger.Payments.many;
import static io.claimbuoy.ledger.Payments.pcn;
import static io.claimbuoy.ledger.Payments.reasons;
import static io.claimbuoy.ledger.Payments.sums;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.ledger.application.Charges;
import io.claimbuoy.ledger.application.Charges.Voided;
import io.claimbuoy.ledger.application.PostingStore;
import io.claimbuoy.ledger.application.PostingStore.Backlog;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.application.PostingStore.Share;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.application.Postings;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.platform.messaging.MessageRefused;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.RoundTrips;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@ContextConfiguration(initializers = LedgerServices.class)
@Import({Payments.class, Payments.Breaker.class, RoundTrips.class})
class PostRemittanceIT {

  @Autowired private Payments payments;
  @Autowired private Payments.Breaker breaker;
  @Autowired private RoundTrips trips;
  @Autowired private Postings postings;
  @Autowired private PostingStore store;
  @Autowired private Charges charges;
  @Autowired private List<EventReader> readers;

  @Value("${spring.flyway.url}")
  private String ownerUrl;

  @Value("${spring.flyway.password}")
  private String ownerPassword;

  private Books books;

  @BeforeEach
  void open() {
    books = payments.open();
  }

  private List<String> told() {
    return books.rows("select payload::text from outbox where type = 'ClaimPosted' order by seq");
  }

  private void tell(String type, Map<String, Object> payload) {
    Event event =
        new Event(
            UUID.randomUUID(),
            type,
            1,
            Instant.now(),
            books.tenant,
            books.practice,
            UUID.randomUUID(),
            "00-" + "1".repeat(32) + "-" + "2".repeat(16) + "-01",
            JsonMapper.shared().valueToTree(payload));
    assertThat(
            EventContract.faults(
                "cb.edi.remittance.v1", JsonMapper.shared().writeValueAsString(event)))
        .isEmpty();
    EventReader reader =
        readers.stream()
            .filter(one -> one.name().equals("remittance-claims"))
            .findFirst()
            .orElseThrow();
    books.inside(
        () -> {
          reader.apply(List.of(event));
          return null;
        });
  }

  @Test
  void theMessagesAboutARemittanceArePostedWithNoMoreThanTheirContractAsksFor() {
    payments.claims(books, 1, 15_000);
    UUID remittance = UUID.randomUUID();
    Map<String, Object> about = Map.of("remittanceId", remittance, "practiceId", books.practice);

    tell(
        "RemittanceReceived",
        with(
            about,
            Map.of(
                "payerId",
                books.payer,
                "trace",
                "ZZTRACE",
                "paymentDate",
                "2026-12-23",
                "method",
                "ACH",
                "totalCents",
                7_500,
                "claimCount",
                1,
                "providerAdjustments",
                List.of(
                    Map.of(
                        "id",
                        UUID.randomUUID(),
                        "reason",
                        "WO",
                        "fiscalPeriodEnd",
                        "2026-12-31",
                        "amountCents",
                        500)))));
    tell(
        "RemittanceClaimReceived",
        with(
            about,
            Map.of(
                "position",
                1,
                "pcn",
                pcn(1),
                "status",
                "1",
                "chargeCents",
                15_000,
                "paidCents",
                8_000,
                "patientCents",
                2_000,
                "held",
                false,
                "issues",
                List.of(),
                "adjustments",
                List.of(),
                "lines",
                List.of(
                    Map.of(
                        "lineNumber",
                        1,
                        "code",
                        "ZZ101",
                        "modifiers",
                        List.of(),
                        "chargeCents",
                        15_000,
                        "paidCents",
                        8_000,
                        "adjustments",
                        List.of(
                            Map.of("group", "CO", "reason", "ZZ001", "amountCents", 5_000),
                            Map.of("group", "PR", "reason", "ZZ003", "amountCents", 2_000)))))));
    tell("RemittanceCompleted", with(about, Map.of("claimCount", 1)));

    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);
    assertThat(sums(books))
        .containsExactly("1020 7500", "1100 -15000", "1200 2000", "2100 500", "4100 5000");
  }

  private static Map<String, Object> with(Map<String, Object> some, Map<String, Object> more) {
    Map<String, Object> all = new HashMap<>(some);
    all.putAll(more);
    return all;
  }

  @Test
  void theCaseGv01IsPostedAndTold() {
    payments.claims(books, 1, 15_000);

    UUID remittance = payments.stage(books, List.of(gv01(1)));
    payments.untilSettled(books, remittance, State.POSTED);

    assertThat(sums(books)).containsExactly("1020 8000", "1100 -15000", "1200 2000", "4100 5000");
    assertThat(books.balances()).contains("1100 0", "1200 2000");
    assertThat(
            books.rows(
                "select distinct effective_on::text from journal_entry where kind = 'REMITTANCE'"))
        .containsExactly("2026-12-23");
    assertThat(told())
        .singleElement()
        .satisfies(one -> assertThat(EventContract.faults("cb.ledger.money.v1", one)).isEmpty())
        .asString()
        .contains(
            "\"openCents\": 0", "\"allowedCents\": 10000", "\"payerClaimNumber\": \"PAYER-PCN1\"");
  }

  @Test
  void sameFileTwiceNoChange() {
    payments.claims(books, 3, 15_000);
    UUID remittance = payments.stage(books, many(3));
    payments.untilSettled(books, remittance, State.POSTED);
    List<String> before = books.lines();

    assertThat(payments.post(books, remittance)).isEqualTo(State.POSTED);

    assertThat(books.lines()).isEqualTo(before);
    assertThat(told()).hasSize(3);
  }

  @Test
  void killAt57ContinuesAt() {
    payments.claims(books, 300, 15_000);
    List<PaidClaim> claims = new ArrayList<>(many(300));
    claims.set(9, broken(10));
    breaker.cutAt("settle", 57);

    UUID remittance = payments.stage(books, claims);
    await()
        .atMost(Duration.ofSeconds(60))
        .until(
            () ->
                books
                    .rows(
                        "select status from batch_job_execution join batch_job_execution_params"
                            + " using (job_execution_id) where parameter_value = '"
                            + remittance
                            + "'")
                    .contains("FAILED"));
    assertThat(books.rows("select posted || ' ' || parked from remit_posting"))
        .containsExactly("55 1");

    assertThat(payments.post(books, remittance)).isEqualTo(State.POSTED_WITH_EXCEPTIONS);

    assertThat(books.rows("select posted || ' ' || parked from remit_posting"))
        .containsExactly("299 1");
    assertThat(books.rows("select count(*)::text from journal_entry where kind = 'REMITTANCE'"))
        .containsExactly("300");
    assertThat(sums(books)).startsWith("1020 " + 300 * 8_000);
    assertThat(told()).hasSize(299);
    assertThat(books.difference()).isZero();
  }

  @Test
  void theClaimsOfACompanyThatTheDatabaseHasNotCountedYetAreHeldAtOnce() {
    JdbcClient owner =
        JdbcClient.create(new DriverManagerDataSource(ownerUrl, "ledger_owner", ownerPassword));
    payments.claims(payments.open(), 3, 15_000);
    owner.sql("analyze account_balance, claim_ref, claim_line_ref, claim_pcn_ref").update();
    payments.claims(books, 300, 15_000);
    List<String> numbers = IntStream.rangeClosed(1, 100).mapToObj(Payments::pcn).toList();

    long start = System.nanoTime();
    books.inside(
        () -> {
          store.holdClaims(books.practice, numbers, List.of());
          return null;
        });

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
  }

  @Test
  void oneBadOf100() {
    payments.claims(books, 100, 15_000);
    List<PaidClaim> claims = new ArrayList<>(many(100));
    claims.set(41, broken(42));

    UUID remittance = payments.stage(books, claims);
    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);

    assertThat(books.rows("select posted || ' ' || parked from remit_posting"))
        .containsExactly("99 1");
    assertThat(sums(books)).contains("1020 800000", "2100 -8000");
    assertThat(reasons(books)).containsExactly("HELD_BY_CHECK 8000 [\"FAILED\"]");
  }

  @Test
  void twoWorkersPostAClaimOnce() throws Exception {
    payments.claims(books, 150, 15_000);
    UUID remittance = payments.stage(books, many(150));

    CompletableFuture.allOf(
            Stream.generate(() -> CompletableFuture.runAsync(() -> tryToPost(remittance)))
                .limit(3)
                .toArray(CompletableFuture[]::new))
        .join();
    payments.untilSettled(books, remittance, State.POSTED);

    assertThat(books.rows("select count(*)::text from journal_entry where kind = 'REMITTANCE'"))
        .containsExactly("150");
    assertThat(
            books.rows(
                "select distinct balance_cents::text from account_balance where account_code = 1100"))
        .containsExactly("0");
  }

  private void tryToPost(UUID remittance) {
    try {
      payments.post(books, remittance);
    } catch (RuntimeException otherWorker) {
      assertThat(otherWorker).isNotNull();
    }
  }

  @Test
  void aSecondAnswerInTheSameFileNeedsAPerson() {
    payments.claims(books, 1, 15_000);

    UUID remittance = payments.stage(books, List.of(gv01(1), gv01(1)));
    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);

    assertThat(sums(books))
        .containsExactly("1020 16000", "1100 -15000", "1200 2000", "2100 -8000", "4100 5000");
    assertThat(reasons(books)).containsExactly("ALREADY_DECIDED 8000 []");
  }

  @Test
  void aClaimSplitOverTwoFilesIsDecidedLineByLine() {
    payments.claims(books, 1, 15_000, 9_000);
    UUID first = payments.stage(books, List.of(gv01(1)));
    payments.untilSettled(books, first, State.POSTED);
    assertThat(told().getFirst()).contains("\"openCents\": 9000");

    UUID second =
        payments.stage(
            books,
            List.of(claim(pcn(1), "1", line(2, 9_000, 6_000, adjustment("CO", "ZZ001", 3_000)))));
    payments.untilSettled(books, second, State.POSTED);

    assertThat(told()).hasSize(2).last().asString().contains("\"openCents\": 0");
    assertThat(sums(books)).containsExactly("1020 14000", "1100 -24000", "1200 2000", "4100 8000");
  }

  @Test
  void moneyForAClaimNobodyKnowsIsParked() {
    UUID remittance = payments.stage(books, List.of(gv01(1)));
    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);

    assertThat(sums(books)).containsExactly("1020 8000", "2100 -8000");
    assertThat(reasons(books)).containsExactly("CLAIM_NOT_FOUND 8000 []");
  }

  @Test
  void anUnknownCodeIsNamed() {
    payments.claims(books, 1, 15_000);
    PaidClaim strange =
        claim(pcn(1), "1", line(1, 15_000, 8_000, adjustment("PI", "ZZ099", 7_000)));

    UUID remittance = payments.stage(books, List.of(strange));
    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);

    assertThat(reasons(books)).containsExactly("UNMAPPED_CODE 8000 [\"PI ZZ099\"]");
  }

  @Test
  void aPaymentThatDoesNotAddUpIsReported() {
    payments.claims(books, 1, 15_000);

    UUID remittance = payments.stage(books, 8_001, List.of(gv01(1)));

    payments.untilSettled(books, remittance, State.POSTED_WITH_DIFFERENCE);
  }

  @Test
  void fullDenialMakesNoEntry() {
    payments.claims(books, 1, 15_000);
    PaidClaim denied = claim(pcn(1), "4", line(1, 15_000, 0, adjustment("CO", "ZZ010", 15_000)));

    UUID remittance = payments.stage(books, List.of(denied));
    payments.untilSettled(books, remittance, State.POSTED);

    assertThat(sums(books)).isEmpty();
    assertThat(books.balances()).contains("1100 15000");
    assertThat(books.rows("select state from remit_claim_posting")).containsExactly("NO_MONEY");
    assertThat(told())
        .singleElement()
        .asString()
        .contains("\"deniedCodes\": [\"CO ZZ010\"]", "\"openCents\": 15000");
  }

  @Test
  void theEntriesOfTheProviderLevelOfGv04AreParked() {
    payments.claims(books, 3, 15_000, 9_000);
    UUID remittance = UUID.randomUUID();
    List<PaidClaim> claims =
        List.of(
            claim(pcn(1), "1", line(1, 15_000, 8_000, adjustment("CO", "ZZ001", 7_000))),
            claim(pcn(2), "1", line(1, 15_000, 13_000, adjustment("CO", "ZZ001", 2_000))),
            claim(pcn(3), "1", line(2, 9_000, 6_000, adjustment("CO", "ZZ001", 3_000))));

    payments.stage(
        books, 23_125, claims, entry(remittance, "L6", -125), entry(remittance, "WO", 4_000));
    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);

    assertThat(sums(books)).contains("1020 23125", "2100 3875");
    assertThat(reasons(books))
        .containsExactly("PROVIDER_LEVEL -125 [\"L6\"]", "PROVIDER_LEVEL 4000 [\"WO\"]");
    assertThat(
            books.rows(
                "select count(*)::text from provider_adjustment where state = 'PARKED' and entry_id is not null"))
        .containsExactly("2");
  }

  @Test
  void aFileThatMissesAClaimIsNoticed() {
    UUID remittance = payments.stage(books, many(2));
    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);
    assertThat(books.inside(postings::backlog)).isEqualTo(new Backlog(2, 0));

    books.change(
        "update remit_posting set state = 'STAGING', state_at = now() - interval '16 minutes'");

    assertThat(books.inside(postings::backlog)).isEqualTo(new Backlog(2, 1));
  }

  @Test
  void theShareThatNeededNobodyIsCounted() {
    payments.claims(books, 1, 15_000);
    UUID remittance = payments.stage(books, many(2));
    payments.untilSettled(books, remittance, State.POSTED_WITH_EXCEPTIONS);
    assertThat(books.inside(postings::share)).isEqualTo(new Share(2, 1));

    books.change(
        "update posting_exception set state = 'SOLVED', solved_at = now(), solution = 'RETRIED'");
    assertThat(books.inside(postings::share)).isEqualTo(new Share(2, 2));

    books.change("update posting_exception set solved_by = gen_random_uuid()");
    assertThat(books.inside(postings::share)).isEqualTo(new Share(2, 1));
  }

  @Test
  void aPaidVisitCannotBeTakenBack() {
    payments.claims(books, 1, 15_000);
    UUID remittance = payments.stage(books, List.of(gv01(1)));
    payments.untilSettled(books, remittance, State.POSTED);
    UUID visit =
        UUID.fromString(
            books
                .rows("select source_id::text from journal_entry where kind = 'CHARGE'")
                .getFirst());

    assertThatThrownBy(
            () ->
                books.inside(
                    () -> {
                      charges.takeBack(List.of(new Voided(visit, books.practice, Instant.now())));
                      return null;
                    }))
        .isInstanceOf(MessageRefused.class);
  }

  private ProviderEntry entry(UUID remittance, String reason, long cents) {
    return new ProviderEntry(
        UUID.randomUUID(), remittance, books.practice, books.payer, reason, "ZZREF", cents);
  }

  @Test
  void postingManyClaimsAsksAsOftenAsPostingOne() {
    posting(1);
    int one = posting(1);
    int many = posting(50);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one);
  }

  private int posting(int claims) {
    books = payments.open();
    payments.claims(books, claims, 15_000);
    List<PaidClaim> mixed = new ArrayList<>(many(claims));
    mixed.add(gv01(1));
    UUID remittance = payments.stageSilently(books, mixed);
    int count =
        trips.during(
            () ->
                assertThat(payments.post(books, remittance))
                    .isEqualTo(State.POSTED_WITH_EXCEPTIONS));
    assertThat(told()).hasSize(claims);
    return count;
  }
}
