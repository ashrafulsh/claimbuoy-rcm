package io.claimbuoy.ledger;

import static io.claimbuoy.ledger.Payments.adjustment;
import static io.claimbuoy.ledger.Payments.back;
import static io.claimbuoy.ledger.Payments.claim;
import static io.claimbuoy.ledger.Payments.corrected;
import static io.claimbuoy.ledger.Payments.gv01;
import static io.claimbuoy.ledger.Payments.line;
import static io.claimbuoy.ledger.Payments.nothingPaid;
import static io.claimbuoy.ledger.Payments.pcn;
import static io.claimbuoy.ledger.Payments.reasons;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.ledger.adapter.in.schedule.PostingRetries;
import io.claimbuoy.ledger.application.PostingExceptions;
import io.claimbuoy.ledger.application.PostingExceptions.Ask;
import io.claimbuoy.ledger.application.PostingExceptions.LineChoice;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.application.Postings;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.ledger.domain.posting.ByHand.Typed;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.WayOut;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.RoundTrips;
import java.util.List;
import java.util.Random;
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
import org.springframework.web.ErrorResponseException;

@SpringBootTest
@ContextConfiguration(initializers = LedgerServices.class)
@Import({Payments.class, Payments.Breaker.class, RoundTrips.class})
class ReversalIT {

  private static final String NOTE = "The payer told us on the phone";

  @Autowired private Payments payments;
  @Autowired private PostingExceptions exceptions;
  @Autowired private PostingRetries retries;
  @Autowired private RoundTrips trips;

  @Value("${spring.flyway.url}")
  private String ownerUrl;

  @Value("${spring.flyway.password}")
  private String ownerPassword;

  private Books books;

  @BeforeEach
  void open() {
    books = payments.open();
  }

  private UUID post(int day, PaidClaim... claims) {
    List<PaidClaim> all = List.of(claims);
    return payments.posted(books, day, all, carried(all));
  }

  private ProviderEntry[] carried(List<PaidClaim> claims) {
    long total = claims.stream().mapToLong(PaidClaim::paidCents).sum();
    return total < 0
        ? new ProviderEntry[] {
          new ProviderEntry(
              UUID.randomUUID(), UUID.randomUUID(), books.practice, books.payer, "FB", null, total)
        }
        : new ProviderEntry[0];
  }

  private List<String> sums() {
    return books.rows(
        """
        with moved as (
          select case account_code when 2310 then 1020 else account_code end as account, amount_cents
            from journal_line line join journal_entry entry on entry.id = line.entry_id
           where entry.kind <> 'CHARGE')
        select account || ' ' || sum(amount_cents) from moved group by account order by account
        """);
  }

  private List<String> balances() {
    return books.rows(
        """
        with cash as (
          select 1020 as account, sum(balance_cents) as cents, '' as dim from account_balance
           where account_code in (1020, 2310) having count(*) > 0),
        others as (
          select account_code, balance_cents, dim_key::text from account_balance
           where account_code not in (1020, 2310))
        select account || ' ' || cents
          from (select * from cash union all select * from others) every order by account, dim
        """);
  }

  private List<String> states() {
    return books.rows(
        """
        select claim.state from remit_claim_posting claim join remit_posting payment using (remittance_id)
         order by payment.payment_date, payment.created_at, claim.position
        """);
  }

  private List<String> told() {
    return books.rows(
        """
        select concat_ws(' ', payload #>> '{payload,kind}', payload #>> '{payload,undecides}')
          from outbox where type = 'ClaimPosted' order by seq
        """);
  }

  private List<String> decided() {
    return books.rows(
        """
        select cardinality(decided_lines)::text from remit_claim_posting
         where state in ('POSTED', 'NO_MONEY') order by posted_seq
        """);
  }

  private List<String> waiting() {
    return books.rows(
        "select reason from posting_exception where state = 'OPEN' order by created_at, reason");
  }

  private List<String> tasks() {
    return books.rows("select kind || ' ' || state from ledger_task order by kind, created_at");
  }

  private String exception(String reason) {
    return books
        .rows(
            "select id::text from posting_exception where state = 'OPEN' and reason = '%s'"
                .formatted(reason))
        .getFirst();
  }

  private void solve(String id, Ask ask) {
    TenantContext.run(
        TenantScope.wholeTenant(books.tenant), () -> exceptions.solve(UUID.fromString(id), ask));
  }

  private static Ask ask(WayOut way) {
    return new Ask(way, null, null, List.of(), null);
  }

  private void retry() {
    TenantContext.run(TenantScope.wholeTenant(books.tenant), retries::retry);
  }

  private void balanced() {
    assertThat(books.difference()).isZero();
    assertThat(books.rows("select sum(amount_cents)::text from journal_line")).containsExactly("0");
  }

  @Test
  void theReversalAndTheCorrectionOfGv05InOneFile() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));

    UUID second = post(1, back(gv01(1)), corrected(1, 6_000, 4_000));

    assertThat(sums()).containsExactly("1020 6000", "1100 -15000", "1200 4000", "4100 5000");
    assertThat(states()).containsExactly("REVERSED", "POSTED", "POSTED");
    assertThat(told()).containsExactly("DECISION", "REVERSAL true", "CORRECTION");
    assertThat(
            books.rows("select payload::text from outbox where type = 'ClaimPosted' order by seq"))
        .allSatisfy(one -> assertThat(EventContract.faults("cb.ledger.money.v1", one)).isEmpty());
    assertThat(Payments.state(books, second)).isEqualTo("POSTED");
    assertThat(
            books.rows(
                """
                select kind || ' ' || (reverses_entry_id is not null) from journal_entry
                 where kind not in ('CHARGE', 'PROVIDER_LEVEL') order by posted_seq
                """))
        .containsExactly("REMITTANCE false", "REMITTANCE_REVERSAL true", "REMITTANCE false");
    assertThat(tasks()).containsExactly("WAIT_CORRECTION DONE");
    balanced();
  }

  @Test
  void theCorrectionMayComeInALaterFile() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));

    post(1, back(gv01(1)));

    assertThat(balances()).contains("1100 15000", "1200 0");
    assertThat(tasks()).containsExactly("WAIT_CORRECTION OPEN");
    assertThat(books.rows("select (due_on - current_date)::text from ledger_task"))
        .containsExactly("14");

    post(2, corrected(1, 6_000, 4_000));

    assertThat(sums()).containsExactly("1020 6000", "1100 -15000", "1200 4000", "4100 5000");
    assertThat(tasks()).containsExactly("WAIT_CORRECTION DONE");
    balanced();
  }

  @Test
  void aVoidedClaimWaitsForNothing() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    books.change(
        """
        insert into claim_pcn_ref (tenant_id, pcn, practice_id, claim_id, seq, frequency)
        select tenant_id, 'PCNVOID', practice_id, claim_id, 2, '8' from claim_pcn_ref
        """);

    post(1, back(gv01(1)));

    assertThat(tasks()).isEmpty();
  }

  @Test
  void fullDenialThenCorrection() {
    payments.claims(books, 1, 15_000);
    post(0, nothingPaid(1));

    post(1, back(nothingPaid(1)));

    assertThat(sums()).isEmpty();
    assertThat(states()).containsExactly("REVERSED", "NO_MONEY");
    assertThat(told()).containsExactly("DECISION", "REVERSAL true");

    post(2, gv01(1));

    assertThat(sums()).containsExactly("1020 8000", "1100 -15000", "1200 2000", "4100 5000");
    assertThat(waiting()).isEmpty();
  }

  @Test
  void partlyDeniedClaim() {
    payments.claims(books, 1, 15_000, 9_000);
    PaidClaim partly =
        claim(
            pcn(1),
            "1",
            line(1, 15_000, 8_000, adjustment("CO", "ZZ001", 7_000)),
            line(2, 9_000, 0, adjustment("CO", "ZZ010", 9_000)));
    post(0, partly);

    post(1, back(partly));

    assertThat(balances()).contains("1100 15000", "1100 9000");
    assertThat(decided()).containsExactly("0");
    post(2, partly);
    assertThat(waiting()).isEmpty();
    assertThat(balances()).contains("1100 0", "1100 9000");
  }

  @Test
  void denialReversedTwiceIsRefused() {
    payments.claims(books, 1, 15_000);
    post(0, nothingPaid(1));

    post(1, back(nothingPaid(1)), back(nothingPaid(1)));

    assertThat(states()).containsExactly("REVERSED", "NO_MONEY", "PARKED");
    assertThat(waiting()).containsExactly("REVERSAL_WITHOUT_ORIGINAL");
  }

  @Test
  void twiceIsRefused() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    post(1, back(gv01(1)));

    post(2, back(gv01(1)));

    assertThat(waiting()).containsExactly("REVERSAL_WITHOUT_ORIGINAL");
    assertThat(balances()).contains("1020 -8000", "1100 15000", "2100 8000");
    balanced();
  }

  @Test
  void theMissingPatientPartIsNoted() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    PaidClaim without =
        new PaidClaim(
            pcn(1),
            "PAYER-PCN1",
            "22",
            -15_000,
            -8_000,
            false,
            List.of(),
            List.of(line(1, -15_000, -8_000, adjustment("CO", "ZZ001", -5_000))));

    post(1, without);

    assertThat(balances()).contains("1100 15000", "1200 0");
    assertThat(books.rows("select note from remit_claim_posting where note is not null"))
        .containsExactly("REVERSAL_PR_OMITTED");
  }

  @Test
  void anotherDifferenceNeedsAPerson() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));

    post(
        1,
        claim(
            pcn(1),
            "22",
            line(
                1,
                -15_000,
                -8_000,
                adjustment("CO", "ZZ001", -5_001),
                adjustment("PR", "ZZ003", -1_999))));

    assertThat(waiting()).containsExactly("REVERSAL_DIFFERS");
    assertThat(states()).containsExactly("POSTED", "PARKED");
    assertThat(balances()).contains("1020 0", "1100 0", "1200 2000", "2100 8000");
  }

  @Test
  void byHandProtectsTheOriginal() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    post(1, claim(pcn(1), "22", line(1, -15_000, -8_000, adjustment("PR", "ZZ003", -2_000))));
    solveByHand();

    assertThat(states()).containsExactly("REVERSED", "POSTED");
    assertThat(balances()).contains("1020 0", "1100 15000", "1200 0", "2100 0", "4100 0");
    assertThat(told()).containsExactly("DECISION", "REVERSAL true");
    assertThat(decided()).containsExactly("0");
    balanced();
  }

  @Test
  void byHandThatTakesBackLessThanTheFileNeedsASecondPerson() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    post(
        1,
        claim(
            pcn(1),
            "22",
            line(
                1,
                -15_000,
                -8_000,
                adjustment("CO", "ZZ001", -5_001),
                adjustment("PR", "ZZ003", -1_999))));
    List<String> before = balances();

    assertThatThrownBy(this::solveByHand).hasMessageContaining("second person");

    assertThat(waiting()).containsExactly("REVERSAL_DIFFERS");
    assertThat(states()).containsExactly("POSTED", "PARKED");
    assertThat(balances()).isEqualTo(before);
  }

  private void solveByHand() {
    UUID ours =
        UUID.fromString(books.rows("select claim_line_id::text from claim_line_ref").getFirst());

    solve(
        exception("REVERSAL_DIFFERS"),
        new Ask(
            WayOut.POST_BY_HAND,
            null,
            null,
            List.of(new LineChoice(ours, null, new Typed(ours, -8_000, -5_000, 0, -2_000))),
            NOTE));
  }

  @Test
  void beforeOriginal() {
    payments.claims(books, 1, 15_000);
    UUID later = post(1, back(gv01(1)));
    assertThat(waiting()).containsExactly("REVERSAL_WITHOUT_ORIGINAL");
    retry();
    assertThat(waiting()).hasSize(1);

    post(0, gv01(1));
    retry();

    assertThat(states()).containsExactly("REVERSED", "POSTED");
    assertThat(balances()).contains("1020 0", "1100 15000", "1200 0", "2100 0", "4100 0");
    assertThat(Payments.state(books, later)).isEqualTo("POSTED");
    balanced();
  }

  @Test
  void neverTakesBackWhatFollows() {
    payments.claims(books, 1, 15_000);
    post(0, back(gv01(1)));

    post(1, gv01(1));
    retry();

    assertThat(waiting()).containsExactly("REVERSAL_WITHOUT_ORIGINAL");
    assertThat(states()).containsExactly("PARKED", "POSTED");
  }

  @Test
  void chooseOriginal() {
    payments.claims(books, 1, 15_000);
    post(0, back(gv01(1)));
    post(0, gv01(1));
    retry();
    String id = exception("REVERSAL_WITHOUT_ORIGINAL");

    UUID wanted =
        TenantContext.<UUID, RuntimeException>call(
            TenantScope.wholeTenant(books.tenant),
            () -> exceptions.originals(UUID.fromString(id)).getFirst().id());
    assertThatThrownBy(
            () ->
                solve(
                    id, new Ask(WayOut.CHOOSE_ORIGINAL, null, UUID.randomUUID(), List.of(), null)))
        .isInstanceOf(ErrorResponseException.class);
    solve(id, new Ask(WayOut.CHOOSE_ORIGINAL, null, wanted, List.of(), null));

    assertThat(states()).containsExactly("POSTED", "REVERSED");
    assertThat(waiting()).isEmpty();
    assertThat(balances()).contains("1020 0", "1100 15000", "1200 0", "2100 0");
  }

  @Test
  void ofParkedSecondPayment() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    UUID second = post(1, gv01(1));
    assertThat(waiting()).containsExactly("ALREADY_DECIDED");

    post(2, back(gv01(1)));

    assertThat(waiting()).isEmpty();
    assertThat(states()).containsExactly("POSTED", "CANCELLED", "CANCELLED");
    assertThat(books.rows("select solution from posting_exception")).containsExactly("CANCELLED");
    assertThat(Payments.state(books, second)).isEqualTo("POSTED");
    assertThat(sums())
        .containsExactly("1020 8000", "1100 -15000", "1200 2000", "2100 0", "4100 5000");
    assertThat(told()).containsExactly("DECISION");
    balanced();
  }

  @Test
  void ofAcceptedSecondPayment() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    post(1, gv01(1));
    solve(exception("ALREADY_DECIDED"), ask(WayOut.ACCEPT_OVERPAYMENT));
    assertThat(balances()).contains("1100 -8000");

    post(2, back(gv01(1)));

    assertThat(states()).containsExactly("POSTED", "REVERSED", "POSTED");
    assertThat(sums())
        .containsExactly("1020 8000", "1100 -15000", "1200 2000", "2100 0", "4100 5000");
    assertThat(told()).endsWith("REVERSAL false");
    assertThat(tasks()).isEmpty();
    post(3, back(gv01(1)));
    assertThat(states()).containsExactly("REVERSED", "REVERSED", "POSTED", "POSTED");
    assertThat(told()).endsWith("REVERSAL true");
  }

  @Test
  void withCorrectionInTheFile() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    post(1, gv01(1));

    post(2, back(gv01(1)), corrected(1, 6_000, 4_000));

    assertThat(states()).containsExactly("REVERSED", "PARKED", "POSTED", "POSTED");
    assertThat(waiting()).containsExactly("ALREADY_DECIDED");
    assertThat(balances()).contains("1100 0", "1200 4000", "2100 -8000");
  }

  @Test
  void parkedOriginalThenBothInOneFile() {
    for (long[] figures : new long[][] {{6_000, 4_000}, {8_000, 2_000}}) {
      books = payments.open();
      payments.claims(books, 1, 15_000);
      PaidClaim unknown =
          claim(
              pcn(1),
              "1",
              line(
                  1,
                  15_000,
                  8_000,
                  adjustment("CO", "ZZ099", 5_000),
                  adjustment("PR", "ZZ003", 2_000)));
      post(0, unknown);
      assertThat(waiting()).containsExactly("UNMAPPED_CODE");

      post(1, back(unknown), corrected(1, figures[0], figures[1]));

      assertThat(states()).containsExactly("CANCELLED", "CANCELLED", "POSTED");
      assertThat(waiting()).isEmpty();
      assertThat(sums())
          .containsExactly(
              "1020 " + figures[0], "1100 -15000", "1200 " + figures[1], "2100 0", "4100 5000");
    }
  }

  @Test
  void correctionListedFirst() {
    for (long[] figures : new long[][] {{6_000, 4_000}, {8_000, 2_000}}) {
      books = payments.open();
      payments.claims(books, 1, 15_000);
      post(0, gv01(1));

      UUID second = post(1, corrected(1, figures[0], figures[1]), back(gv01(1)));

      assertThat(states()).containsExactly("REVERSED", "POSTED", "POSTED");
      assertThat(waiting()).isEmpty();
      assertThat(Payments.state(books, second)).isEqualTo("POSTED");
      assertThat(balances())
          .contains("1020 " + figures[0], "1100 0", "1200 " + figures[1], "2100 0", "4100 5000");
      assertThat(told()).containsExactly("DECISION", "REVERSAL true", "CORRECTION");
      balanced();
    }
  }

  @Test
  void parkedDenialIsNotMoney() {
    payments.claims(books, 1, 15_000);
    post(0, nothingPaid(1));
    post(1, nothingPaid(1));
    assertThat(states()).containsExactly("NO_MONEY", "PARKED");

    post(2, back(nothingPaid(1)));

    assertThat(states()).containsExactly("REVERSED", "PARKED", "NO_MONEY");
  }

  @Test
  void theNumberOfThePayerFindsAClaimWithAnotherNumberOfOurs() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    PaidClaim same = back(gv01(1));

    post(
        1,
        new PaidClaim(
            "OTHER",
            same.payerClaimNumber(),
            "22",
            same.chargeCents(),
            same.paidCents(),
            false,
            List.of(),
            same.lines()));

    assertThat(states()).containsExactly("REVERSED", "POSTED");
  }

  @Test
  void aReversalInAClosedMonthIsBookedInTheNext() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    books.change("update fiscal_period set state = 'CLOSED', closed_at = now()");

    post(1, back(gv01(1)));

    assertThat(
            books.rows(
                "select effective_on::text from journal_entry where kind = 'REMITTANCE_REVERSAL'"))
        .containsExactly("2027-01-01");
  }

  @Test
  void inParallelWithOriginal() {
    payments.claims(books, 1, 15_000);

    CompletableFuture.allOf(
            Stream.of(new Object[] {0, gv01(1)}, new Object[] {1, back(gv01(1))})
                .map(
                    one -> CompletableFuture.runAsync(() -> post((int) one[0], (PaidClaim) one[1])))
                .toArray(CompletableFuture[]::new))
        .join();
    retry();

    assertThat(states()).containsExactly("REVERSED", "POSTED");
    assertThat(balances()).contains("1020 0", "1100 15000", "1200 0");
    balanced();
  }

  private UUID chargeLine() {
    return UUID.fromString(
        books.rows("select charge_line_id::text from claim_line_ref").getFirst());
  }

  private void move(EntryKind kind, long cents, Account from, UUID payer, Account to, UUID next) {
    UUID patient = UUID.fromString(books.rows("select id::text from patient_account").getFirst());
    UUID line = chargeLine();
    books.post(
        new JournalEntry(
            books.practice,
            kind,
            Payments.PAID_ON,
            new Source(SourceType.TRANSFER, UUID.randomUUID(), 1),
            null,
            null,
            List.of(
                new JournalLine(
                    from,
                    -cents,
                    new Dimensions(line, null, null, payer, patient, null, Books.DAY)),
                new JournalLine(
                    to, cents, new Dimensions(line, null, null, next, patient, null, Books.DAY)))));
  }

  private List<String> undone() {
    return books.rows(
        """
        select entry.kind || ' ' || undo.amount_cents from line_undo undo
          join journal_entry entry on entry.id = undo.entry_id order by entry.posted_seq
        """);
  }

  @Test
  void aLateSecondCoverageOfGv21ComesBack() {
    UUID next = UUID.randomUUID();
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    move(EntryKind.TRANSFER, 2_000, Account.AR_PATIENT, books.payer, Account.AR_INSURANCE, next);
    assertThat(balances()).contains("1100 2000", "1200 0");

    post(1, back(gv01(1)));

    assertThat(undone()).containsExactly("TRANSFER_UNDO 2000");
    assertThat(balances()).contains("1100 0", "1100 15000", "1200 0");
    assertThat(sums()).containsExactly("1020 0", "1100 0", "1200 0", "4100 0");
    balanced();
  }

  @Test
  void aDenialMovedToThePatientOfGv20ComesBackBeforeItIsPaid() {
    payments.claims(books, 1, 15_000);
    post(0, nothingPaid(1));
    move(EntryKind.TRANSFER, 15_000, Account.AR_INSURANCE, books.payer, Account.AR_PATIENT, null);

    post(1, back(nothingPaid(1)), gv01(1));

    assertThat(undone()).containsExactly("TRANSFER_UNDO 15000");
    assertThat(balances()).contains("1020 8000", "1100 0", "1200 2000", "4100 5000");
    assertThat(waiting()).isEmpty();
  }

  @Test
  void aWriteOffThatComesBackIsATask() {
    payments.claims(books, 1, 15_000);
    post(0, nothingPaid(1));
    move(EntryKind.WRITE_OFF, 15_000, Account.AR_INSURANCE, books.payer, Account.WRITE_OFF, null);

    post(1, back(nothingPaid(1)), gv01(1));

    assertThat(undone()).containsExactly("WRITE_OFF_UNDO 15000");
    assertThat(balances()).contains("4200 0", "1100 0", "1200 2000");
    assertThat(tasks()).containsExactly("WAIT_CORRECTION DONE", "WRITE_OFF_BACK OPEN");
  }

  @Test
  void aMoveIsUndoneOnlyOnce() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    move(
        EntryKind.TRANSFER,
        2_000,
        Account.AR_PATIENT,
        books.payer,
        Account.AR_INSURANCE,
        UUID.randomUUID());
    post(1, back(gv01(1)));
    String again =
        """
        insert into line_undo (tenant_id, practice_id, charge_line_id, undoes_entry_id, amount_cents,
                               cause_type, cause_id, entry_id)
        select tenant_id, practice_id, charge_line_id, undoes_entry_id, 1, 'REVERSAL',
               gen_random_uuid(), entry_id
          from line_undo
        """;

    assertThatThrownBy(() -> books.change(again)).hasMessageContaining("line_undo_not_above");
  }

  @Test
  void aBareRetryChangesNothing() {
    payments.claims(books, 1, 15_000);
    post(0, back(gv01(1)));

    solve(exception("REVERSAL_WITHOUT_ORIGINAL"), ask(WayOut.RETRY));

    assertThat(reasons(books)).containsExactly("REVERSAL_WITHOUT_ORIGINAL -8000 []");
    assertThat(sums()).containsExactly("1020 -8000", "2100 8000");
  }

  @Test
  void theBooksHoldInAnyOrderOfFiles() {
    PaidClaim unknown =
        claim(
            pcn(1),
            "1",
            line(
                1,
                15_000,
                8_000,
                adjustment("CO", "ZZ099", 5_000),
                adjustment("PR", "ZZ003", 2_000)));
    List<PaidClaim> answers =
        List.of(
            gv01(1), gv01(2), corrected(1, 6_000, 4_000), nothingPaid(1), nothingPaid(2), unknown);
    for (int seed = 0; seed < 40; seed++) {
      Random chance = new Random(seed);
      books = payments.open();
      payments.claims(books, 2, 15_000);
      for (int day = 0; day < 8; day++) {
        PaidClaim[] file =
            IntStream.rangeClosed(0, chance.nextInt(3))
                .mapToObj(at -> answers.get(chance.nextInt(answers.size())))
                .map(one -> chance.nextBoolean() ? back(one) : one)
                .toArray(PaidClaim[]::new);
        post(day, file);

        assertThat(books.difference()).as("balances of sequence %d", seed).isZero();
        assertThat(
                books.rows(
                    """
                    select (select coalesce(sum(amount_cents), 0) from journal_line)
                           || ' ' || (select coalesce(sum(balance_cents), 0) from account_balance
                                       where account_code = 2100)
                                   + (select coalesce(sum(amount_cents), 0) from posting_exception
                                       where state = 'OPEN')
                           || ' ' || (select count(*) from account_balance
                                       where account_code in (1100, 1200)
                                         and balance_cents not between 0 and 15000)
                    """))
            .as("journal, money that waits and open parts of sequence %d", seed)
            .containsExactly("0 0 0");
      }
    }
  }

  @Test
  void manyReversalsAskAsOftenAsOne() {
    int belowOneChunk = Postings.CHUNK / 2 - 1;
    reversing(1);
    int one = reversing(1);
    int many = reversing(belowOneChunk);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one);
  }

  @Test
  void theOriginalIsFoundThroughAnIndexUnderRowSecurity() {
    reversing(1);
    String search =
        trips.seen().stream().filter(sql -> sql.contains("as has_new")).findFirst().orElseThrow();
    books.change(
        """
        insert into remit_claim_posting
               (tenant_id, practice_id, remittance_id, position, payload, state)
        select tenant_id, practice_id, remittance_id, 1000 + number,
               jsonb_set(payload, '{pcn}', to_jsonb('OTHER' || number)), 'PARKED'
          from (select * from remit_claim_posting where state = 'REVERSED') one,
               generate_series(1, 3000) number
        """);
    JdbcClient.create(new DriverManagerDataSource(ownerUrl, "ledger_owner", ownerPassword))
        .sql("analyze remit_claim_posting")
        .update();
    String filled =
        search
            .replace("any(?)", "any(array['%s']::uuid[])".formatted(UUID.randomUUID()))
            .replace("(? or", "(false or")
            .replace("= back.practice_id and pcn", "= '%s' and pcn".formatted(books.practice));

    assertThat(books.rows("explain " + filled))
        .anySatisfy(step -> assertThat(step).contains("Index Cond").containsPattern("\\bpcn\\b"))
        .noneSatisfy(step -> assertThat(step).contains("Seq Scan on remit_claim_posting"));
  }

  private int reversing(int claims) {
    books = payments.open();
    payments.claims(books, claims, 15_000);
    payments.posted(books, 0, Payments.many(claims));
    List<PaidClaim> file =
        IntStream.rangeClosed(1, claims)
            .boxed()
            .flatMap(at -> Stream.of(back(gv01(at)), corrected(at, 6_000, 4_000)))
            .toList();
    UUID remittance = payments.waiting(books, 1, file, carried(file));
    int count =
        trips.during(() -> assertThat(payments.post(books, remittance)).isEqualTo(State.POSTED));
    assertThat(
            books.rows("select count(*)::text from journal_entry where kind <> 'PROVIDER_LEVEL'"))
        .containsExactly(4 * claims + "");
    return count;
  }
}
