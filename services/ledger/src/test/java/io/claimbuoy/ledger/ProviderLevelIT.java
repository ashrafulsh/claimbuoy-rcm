package io.claimbuoy.ledger;

import static io.claimbuoy.ledger.Payments.adjustment;
import static io.claimbuoy.ledger.Payments.back;
import static io.claimbuoy.ledger.Payments.claim;
import static io.claimbuoy.ledger.Payments.corrected;
import static io.claimbuoy.ledger.Payments.gv01;
import static io.claimbuoy.ledger.Payments.line;
import static io.claimbuoy.ledger.Payments.pcn;
import static io.claimbuoy.ledger.Payments.sums;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.adapter.in.schedule.PostingRetries;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.RoundTrips;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest
@ContextConfiguration(initializers = LedgerServices.class)
@Import({Payments.class, Payments.Breaker.class, RoundTrips.class})
class ProviderLevelIT {

  private static final PaidClaim OTHER =
      claim(pcn(2), "1", line(1, 15_000, 14_000, adjustment("CO", "ZZ001", 1_000)));

  @Autowired private Payments payments;
  @Autowired private PostingRetries retries;
  @Autowired private RoundTrips trips;

  private Books books;

  @BeforeEach
  void open() {
    books = payments.open();
    payments.claims(books, 3, 15_000);
  }

  private ProviderEntry entry(UUID remittance, String reason, String reference, long cents) {
    return new ProviderEntry(
        UUID.randomUUID(), remittance, books.practice, books.payer, reason, reference, cents);
  }

  private UUID post(int day, List<PaidClaim> claims, String reason, String reference, long cents) {
    return payments.posted(books, day, claims, entry(UUID.randomUUID(), reason, reference, cents));
  }

  private List<String> tasks() {
    return books.rows("select kind || ' ' || state from ledger_task order by kind, created_at");
  }

  private List<String> entries() {
    return books.rows(
        """
        select entry.reason || ' ' || entry.state || ' ' || (linked_posting_id is not null)
          from provider_adjustment entry join remit_posting payment using (remittance_id)
         order by payment.payment_date, entry.reason
        """);
  }

  private UUID gv04() {
    UUID remittance = UUID.randomUUID();
    PaidClaim second =
        claim(pcn(1), "1", line(1, 15_000, 13_000, adjustment("CO", "ZZ001", 2_000)));
    return payments.posted(
        books,
        0,
        List.of(OTHER, second),
        entry(remittance, "L6", "ZZREF", -125),
        entry(remittance, "WO", "ZZREF", 4_000));
  }

  @Test
  void theTakebackOfGv04ThatNobodyAnnounced() {
    UUID remittance = gv04();

    assertThat(sums(books)).contains("1020 23125", "2300 4000", "4300 -125");
    assertThat(sums(books)).noneMatch(sum -> sum.startsWith("2100"));
    assertThat(Payments.state(books, remittance)).isEqualTo("POSTED");
    assertThat(entries()).containsExactly("L6 DONE false", "WO OPEN false");
    assertThat(tasks()).containsExactly("TAKEBACK_UNKNOWN OPEN");
  }

  @Test
  void theBalanceForwardOfGv06ReturnsToZero() {
    payments.posted(books, 0, List.of(gv01(1)));

    post(1, List.of(back(gv01(1)), corrected(1, 6_000, 4_000)), "FB", "ZZTRACE", -2_000);

    assertThat(books.balances()).contains("2310 -2000");
    assertThat(books.rows("select amount_cents::text from payer_carry_forward"))
        .containsExactly("2000");

    post(2, List.of(OTHER), "FB", "ZZTRACE", 2_000);

    assertThat(books.balances()).contains("2310 0", "1020 20000");
    assertThat(
            books.rows("select (closed_by_remittance is not null)::text from payer_carry_forward"))
        .containsExactly("true");
    assertThat(entries()).containsExactly("FB DONE false", "FB DONE false");
  }

  @Test
  void aBalanceForwardThatStaysOpenIsATask() {
    post(0, List.of(gv01(1)), "FB", "ZZTRACE", -2_000);
    look();
    assertThat(tasks()).isEmpty();

    books.change("update remit_posting set payment_date = current_date - 46");
    look();
    look();
    assertThat(tasks()).containsExactly("CARRY_FORWARD_OPEN OPEN");

    post(2, List.of(OTHER), "FB", "ZZTRACE", 2_000);
    look();
    assertThat(tasks()).containsExactly("CARRY_FORWARD_OPEN DONE");
  }

  @Test
  void theAnnouncedTakebackOfGv07ReturnsToZero() {
    payments.posted(books, 0, List.of(gv01(1)));

    post(1, List.of(back(gv01(1)), corrected(1, 0, 10_000)), "WO", "PAYER-PCN1", -8_000);

    assertThat(books.balances()).contains("2300 -8000", "1020 8000", "1200 10000");
    assertThat(entries()).containsExactly("WO LINKED true");

    post(2, List.of(OTHER), "WO", "PAYER-PCN1", 8_000);

    assertThat(books.balances()).contains("2300 0", "1020 14000");
    assertThat(entries()).containsExactly("WO LINKED true", "WO LINKED true");
    assertThat(tasks()).noneMatch(task -> task.startsWith("TAKEBACK"));
  }

  @Test
  void aTakebackThatIsExplainedLaterClosesItsTask() {
    post(0, List.of(OTHER), "WO", "PAYER-PCN1", 4_000);
    assertThat(tasks()).containsExactly("TAKEBACK_UNKNOWN OPEN");

    post(1, List.of(gv01(1)), "WO", "PAYER-PCN1", -4_000);

    assertThat(tasks()).containsExactly("TAKEBACK_UNKNOWN DONE");
  }

  @Test
  void anyOtherReasonIsReviewed() {
    post(0, List.of(gv01(1)), "ZZ", null, 700);

    assertThat(sums(books)).contains("1020 7300", "5100 700");
    assertThat(entries()).containsExactly("ZZ REVIEW false");
    assertThat(tasks()).containsExactly("PROVIDER_LEVEL_REVIEW OPEN");
  }

  @Test
  void anEntryOfNothingIsDone() {
    post(0, List.of(gv01(1)), "WO", "PAYER-PCN1", 0);

    assertThat(entries()).containsExactly("WO DONE false");
    assertThat(tasks()).isEmpty();
  }

  private void parkedLikeBefore(UUID remittance, String reason, long cents) {
    UUID id = UUID.randomUUID();
    Dimensions about = new Dimensions(null, null, null, books.payer, null, remittance, null);
    UUID entry =
        books.postOne(
            new JournalEntry(
                books.practice,
                EntryKind.PROVIDER_LEVEL,
                Payments.PAID_ON,
                new Source(SourceType.PROVIDER_ADJUSTMENT, id, 1),
                null,
                null,
                List.of(
                    new JournalLine(Account.ERA_CLEARING, -cents, about),
                    new JournalLine(Account.UNAPPLIED_INSURANCE, cents, about))));
    books.change(
        """
        with parked as (
          insert into provider_adjustment
            (id, tenant_id, practice_id, remittance_id, payer_id, reason, amount_cents, entry_id)
          values ('%s', '%s', '%s', '%s', '%s', '%s', %d, '%s') returning *)
        insert into posting_exception
          (tenant_id, practice_id, provider_adjustment_id, remittance_id, reason, amount_cents)
        select tenant_id, practice_id, id, remittance_id, 'PROVIDER_LEVEL', amount_cents from parked
        """
            .formatted(
                id, books.tenant, books.practice, remittance, books.payer, reason, cents, entry));
  }

  @Test
  void parkedRowsAreMoved() {
    PaidClaim second =
        claim(pcn(1), "1", line(1, 15_000, 13_000, adjustment("CO", "ZZ001", 2_000)));
    UUID remittance = payments.posted(books, 0, List.of(OTHER, second));
    parkedLikeBefore(remittance, "L6", -125);
    parkedLikeBefore(remittance, "WO", 4_000);
    books.change("update remit_posting set state = 'POSTED_WITH_EXCEPTIONS'");
    assertThat(books.balances()).contains("2100 3875");

    look();
    look();

    assertThat(sums(books)).contains("1020 23125", "2100 0", "2300 4000", "4300 -125");
    assertThat(books.rows("select distinct state || ' ' || solution from posting_exception"))
        .containsExactly("SOLVED MOVED");
    assertThat(Payments.state(books, remittance)).isEqualTo("POSTED");
    assertThat(tasks()).containsExactly("TAKEBACK_UNKNOWN OPEN");
    assertThat(
            books.rows(
                "select count(*)::text from journal_entry where kind = 'PROVIDER_LEVEL_MOVE'"))
        .containsExactly("2");
    assertThat(books.difference()).isZero();
  }

  private void look() {
    TenantContext.run(TenantScope.wholeTenant(books.tenant), retries::retry);
  }

  @Test
  void manyEntriesAskAsOftenAsOne() {
    finishing(1);
    int one = finishing(1);

    assertThat(finishing(50)).as("%s", trips.seen()).isEqualTo(one);
  }

  private int finishing(int count) {
    books = payments.open();
    payments.claims(books, 1, 15_000);
    UUID remittance = UUID.randomUUID();
    ProviderEntry[] entries =
        IntStream.range(0, count)
            .boxed()
            .flatMap(
                at ->
                    List.of(
                        entry(remittance, "WO", "ZZREF" + at, 10),
                        entry(remittance, "FB", "ZZREF" + at, -10),
                        entry(remittance, "ZZ", null, 1))
                        .stream())
            .toArray(ProviderEntry[]::new);
    payments.waiting(books, 0, List.of(gv01(1)), entries);
    return trips.during(() -> assertThat(payments.post(books, remittance)).isEqualTo(State.POSTED));
  }
}
