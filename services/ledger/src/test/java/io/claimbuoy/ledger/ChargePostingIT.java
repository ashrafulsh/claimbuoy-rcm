package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.ledger.application.Charges;
import io.claimbuoy.ledger.application.Charges.Finalized;
import io.claimbuoy.ledger.application.Charges.Voided;
import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.domain.ChargedVisit;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.RoundTrips;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ContextConfiguration(initializers = LedgerServices.class)
@Import(RoundTrips.class)
class ChargePostingIT {

  private static final Instant EVENING_IN_CHICAGO = Instant.parse("2026-12-27T03:30:00Z");
  private static final String LINES =
      """
      select concat_ws(' ', entry.kind, entry.effective_on, account_code, amount_cents,
                       case when payer_id is not null then 'payer' end,
                       case when patient_account_id is not null then 'account' end,
                       line.service_date)
        from journal_line line join journal_entry entry on entry.id = line.entry_id
       order by entry.id, no
      """;

  @Autowired private KafkaTemplate<String, String> kafka;
  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  @Autowired private Journal journal;
  @Autowired private Charges charges;
  @Autowired private RoundTrips trips;

  private Books books;
  private Visits visits;

  @BeforeEach
  void open() {
    books = new Books(database, transaction, journal);
    visits = new Visits(kafka, books.tenant);
  }

  @Test
  void theCaseGv01IsPostedOnceHoweverOftenItComes() {
    ChargedVisit visit = books.visit(15_000);
    String event = visits.finalized(visit, UUID.randomUUID(), EVENING_IN_CHICAGO);
    visits.send(visit, event, event);
    visits.send(visit, event, visits.finalized(visit, UUID.randomUUID(), EVENING_IN_CHICAGO));
    awaitEnd(visit);

    assertThat(books.rows(LINES))
        .containsExactly(
            "CHARGE 2026-12-26 1100 15000 payer 2026-12-20",
            "CHARGE 2026-12-26 4000 -15000 payer 2026-12-20",
            "CHARGE 2026-12-26 1100 1 payer 2026-12-20",
            "CHARGE 2026-12-26 4000 -1 payer 2026-12-20");
    assertThat(
            books.rows(
                "select distinct payer_id::text from journal_line where payer_id is not null"))
        .containsExactly(books.payer.toString());
    assertThat(
            books.rows("select payload::text from outbox where destination = 'cb.ledger.money.v1'"))
        .hasSize(2)
        .allSatisfy(
            posted -> assertThat(EventContract.faults("cb.ledger.money.v1", posted)).isEmpty());
  }

  @Test
  void aPatientWithoutCoverageOwesTheCharge() {
    UUID patient = books.patient();
    ChargedVisit visit =
        new ChargedVisit(
            UUID.randomUUID(), books.practice, null, null, Books.DAY, Books.lines(9_900));

    visits.send(visit, visits.finalized(visit, patient, EVENING_IN_CHICAGO));
    awaitEnd(visit);

    assertThat(books.rows(LINES))
        .startsWith(
            "CHARGE 2026-12-26 1200 9900 account 2026-12-20",
            "CHARGE 2026-12-26 4000 -9900 account 2026-12-20");
  }

  @Test
  void aVisitThatCostsNothingMakesNoEntryAndItsVoidNeither() {
    ChargedVisit free = books.visit(0);
    ChargedVisit asSent =
        new ChargedVisit(
            free.encounter(), free.practice(), books.payer, null, Books.DAY, List.of());
    String event =
        visits
            .finalized(free, UUID.randomUUID(), EVENING_IN_CHICAGO)
            .replace(
                "\"lines\":[]",
                "\"lines\":[{\"id\":\""
                    + UUID.randomUUID()
                    + "\",\"code\":\"ZZ301\",\"modifiers\":[],\"units\":1,\"chargeCents\":0}]");
    visits.send(asSent, event, visits.voided(asSent, EVENING_IN_CHICAGO, 0L));
    awaitEnd(asSent);

    assertThat(books.rows("select count(*)::text from journal_entry")).containsExactly("1");
    assertThat(parked()).isEmpty();
  }

  @Test
  void aVoidWritesTheMirror() {
    ChargedVisit visit = books.visit(15_000, 2_500);
    visits.send(
        visit,
        visits.finalized(visit, UUID.randomUUID(), EVENING_IN_CHICAGO),
        visits.voided(visit, EVENING_IN_CHICAGO.plusSeconds(86_400), 17_500L));
    awaitEnd(visit);

    assertThat(books.rows(LINES))
        .startsWith(
            "CHARGE 2026-12-26 1100 15000 payer 2026-12-20",
            "CHARGE 2026-12-26 1100 2500 payer 2026-12-20",
            "CHARGE 2026-12-26 4000 -17500 payer 2026-12-20",
            "CHARGE_VOID 2026-12-27 1100 -15000 payer 2026-12-20",
            "CHARGE_VOID 2026-12-27 1100 -2500 payer 2026-12-20",
            "CHARGE_VOID 2026-12-27 4000 17500 payer 2026-12-20");
    assertThat(books.balances()).containsExactlyInAnyOrder("1100 0", "1100 0", "1100 1", "4000 -1");
  }

  @Test
  void theVoidOfAnUnknownVisitIsParked() {
    ChargedVisit visit = books.visit(15_000);
    visits.send(visit, visits.voided(visit, EVENING_IN_CHICAGO, null));

    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () -> assertThat(parked()).containsExactly("The journal has no charge of this visit."));
    assertThat(books.lines()).isEmpty();
  }

  @Test
  void manyVisitsAskAsOftenAsOne() {
    books.postOne(books.charge(1));
    int one = post(1);
    int many = post(50);

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one).isEqualTo(6);
  }

  @Test
  void manyVoidsAskAsOftenAsOne() {
    int one = takeBack(1);
    int many = takeBack(50);

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one).isEqualTo(9);
  }

  private int post(int count) {
    List<Finalized> visits = IntStream.range(0, count).mapToObj(at -> finalized()).toList();
    return trips.during(
        () ->
            TenantContext.run(
                TenantScope.wholeTenant(books.tenant),
                () -> transaction.executeWithoutResult(status -> charges.post(visits))));
  }

  private int takeBack(int count) {
    List<Finalized> visits = IntStream.range(0, count).mapToObj(at -> finalized()).toList();
    books.inside(
        () -> {
          charges.post(visits);
          return null;
        });
    return trips.during(
        () ->
            TenantContext.run(
                TenantScope.wholeTenant(books.tenant),
                () ->
                    transaction.executeWithoutResult(
                        status ->
                            charges.takeBack(
                                visits.stream()
                                    .map(
                                        visit ->
                                            new Voided(
                                                visit.encounter(),
                                                visit.practice(),
                                                EVENING_IN_CHICAGO))
                                    .toList()))));
  }

  private Finalized finalized() {
    return new Finalized(
        UUID.randomUUID(),
        books.practice,
        UUID.randomUUID(),
        books.payer,
        Books.DAY,
        Books.lines(100, 200),
        EVENING_IN_CHICAGO);
  }

  private void awaitEnd(ChargedVisit behind) {
    UUID last = samePartition(behind.encounter());
    ChargedVisit end =
        new ChargedVisit(last, books.practice, books.payer, null, Books.DAY, Books.lines(1));
    visits.send(end, visits.finalized(end, UUID.randomUUID(), EVENING_IN_CHICAGO));
    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () ->
                assertThat(
                        books.rows(
                            "select count(*)::text from journal_entry where source_id = '"
                                + last
                                + "'"))
                    .containsExactly("1"));
  }

  static UUID samePartition(UUID encounter) {
    UUID other = UUID.randomUUID();
    while (Math.floorMod(other.hashCode(), 6) != Math.floorMod(encounter.hashCode(), 6)) {
      other = UUID.randomUUID();
    }
    return other;
  }

  private List<String> parked() {
    return books.rows(
        "select error_class from inbox where consumer = 'ledger.visit-charges' and state = 'PARKED'");
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Topics {

    @Bean
    KafkaAdmin.NewTopics encounters() {
      return new KafkaAdmin.NewTopics(
          new NewTopic(Visits.TOPIC, 6, (short) 1),
          new NewTopic(Visits.TOPIC + ".dlt", 6, (short) 1));
    }
  }
}
