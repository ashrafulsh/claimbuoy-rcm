package io.claimbuoy.ledger;

import static io.claimbuoy.ledger.Payments.adjustment;
import static io.claimbuoy.ledger.Payments.back;
import static io.claimbuoy.ledger.Payments.claim;
import static io.claimbuoy.ledger.Payments.corrected;
import static io.claimbuoy.ledger.Payments.gv01;
import static io.claimbuoy.ledger.Payments.line;
import static io.claimbuoy.ledger.Payments.nothingPaid;
import static io.claimbuoy.ledger.Payments.pcn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.ledger.application.ApprovalStore.Request;
import io.claimbuoy.ledger.application.Approvals;
import io.claimbuoy.ledger.application.PostingExceptions;
import io.claimbuoy.ledger.application.PostingExceptions.Ask;
import io.claimbuoy.ledger.application.PostingExceptions.LineChoice;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.application.Postings;
import io.claimbuoy.ledger.application.Unposting;
import io.claimbuoy.ledger.domain.posting.ByHand.Typed;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.WayOut;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.RoundTrips;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.web.ErrorResponseException;

@SpringBootTest
@ContextConfiguration(initializers = LedgerServices.class)
@Import({Payments.class, RoundTrips.class})
class UnpostIT {

  private static final String WHY = "Posted from the wrong file";
  private static final String NOTE = "The payer told us on the phone";
  private static final Set<String> MANAGER = Set.of("BILLING_MANAGER");

  @Autowired private Payments payments;
  @Autowired private Approvals approvals;
  @Autowired private PostingExceptions exceptions;
  @Autowired private RoundTrips trips;

  private Books books;
  private final UUID di = UUID.randomUUID();
  private final UUID eve = UUID.randomUUID();

  @BeforeEach
  void open() {
    books = payments.open();
  }

  private <T> T as(UUID person, Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        new TenantScope(books.tenant, person, true, Set.of()), work::get);
  }

  private UUID post(int day, PaidClaim... claims) {
    List<PaidClaim> all = List.of(claims);
    long total = all.stream().mapToLong(PaidClaim::paidCents).sum();
    ProviderEntry[] carried =
        total < 0
            ? new ProviderEntry[] {
              new ProviderEntry(
                  UUID.randomUUID(),
                  UUID.randomUUID(),
                  books.practice,
                  books.payer,
                  "FB",
                  null,
                  total)
            }
            : new ProviderEntry[0];
    UUID remittance = payments.posted(books, day, all, carried);
    books.change(
        "update remit_posting set trace_no = 'ZZFILE%d' where remittance_id = '%s'"
            .formatted(day + 1, remittance));
    return remittance;
  }

  private UUID posting(UUID remittance, int position) {
    return UUID.fromString(
        books
            .rows(
                "select id::text from remit_claim_posting where remittance_id = '%s' and position = %d"
                    .formatted(remittance, position))
            .getFirst());
  }

  private Optional<Request> unpost(UUID remittance, int position) {
    UUID posting = posting(remittance, position);
    return as(di, () -> approvals.unpostClaim(posting, WHY));
  }

  private void unposted(UUID remittance, int position) {
    assertThat(unpost(remittance, position)).isEmpty();
    balanced();
  }

  private void leaving(UUID remittance) {
    books.change(
        """
        update remit_posting set state = 'UNPOSTING', state_at = now(), unpost_reason = '%s'
         where remittance_id = '%s'
        """
            .formatted(WHY, remittance));
  }

  private void file(UUID remittance) {
    Request request = as(di, () -> approvals.unpostFile(remittance, WHY));
    assertThat(as(eve, () -> approvals.approve(request.id(), null, MANAGER)).state().name())
        .isEqualTo("APPROVED");
    assertThat(Payments.state(books, remittance)).isIn("UNPOSTING", "UNPOSTED");
    assertThat(payments.post(books, remittance)).isEqualTo(State.UNPOSTED);
    balanced();
  }

  private static void refused(String code, String text, ThrowingCallable work) {
    assertThatThrownBy(work)
        .isInstanceOfSatisfying(
            ErrorResponseException.class,
            refusal -> {
              assertThat(refusal.getBody().toString()).contains(code);
              assertThat(refusal.getBody().getDetail()).contains(text);
            });
  }

  private void solve(Ask ask) {
    UUID open =
        UUID.fromString(
            books.rows("select id::text from posting_exception where state = 'OPEN'").getFirst());
    as(
        di,
        () -> {
          exceptions.solve(open, ask);
          return null;
        });
  }

  private void solve(WayOut way) {
    solve(new Ask(way, null, null, List.of(), NOTE));
  }

  private void postAgain() {
    UUID line =
        UUID.fromString(books.rows("select claim_line_id::text from claim_line_ref").getFirst());
    solve(
        new Ask(
            WayOut.POST_BY_HAND,
            null,
            null,
            List.of(new LineChoice(line, null, new Typed(line, 8_000, 5_000, 0, 2_000))),
            NOTE));
  }

  private List<String> totals() {
    return books.rows(
        """
        with moved as (
          select case account_code when 2310 then 1020 else account_code end as account, amount_cents
            from journal_line line join journal_entry entry on entry.id = line.entry_id)
        select account || ' ' || sum(amount_cents) from moved where account <> 4000
         group by account having sum(amount_cents) <> 0 order by account
        """);
  }

  private List<String> states() {
    return books.rows(
        """
        select claim.state from remit_claim_posting claim join remit_posting payment using (remittance_id)
         order by payment.payment_date, payment.created_at, claim.position
        """);
  }

  private List<String> problems() {
    return books.rows(
        """
        select concat_ws(' ', reason, state, solution) from posting_exception
         order by created_at, reason
        """);
  }

  private void balanced() {
    assertThat(books.difference()).isZero();
    assertThat(books.rows("select sum(amount_cents)::text from journal_line")).containsExactly("0");
    assertThat(
            books.rows(
                """
                select remittance_id::text from remit_posting payment
                 where state <> 'UNPOSTED' and (posted, parked) <> (
                   select count(*) filter (where state not in ('STAGED', 'PARKED')),
                          count(*) filter (where state = 'PARKED')
                     from remit_claim_posting claim
                    where claim.remittance_id = payment.remittance_id)
                """))
        .isEmpty();
  }

  @Test
  void postUnpostThreeTimes() {
    payments.claims(books, 1, 15_000);
    UUID remittance = post(0, gv01(1));
    List<String> posted = List.of("1020 8000", "1200 2000", "4100 5000");
    List<String> unposted = List.of("1020 8000", "1100 15000", "2100 -8000");
    assertThat(totals()).containsExactlyElementsOf(posted);

    for (int turn = 0; turn < 2; turn++) {
      unposted(remittance, 1);
      assertThat(totals()).containsExactlyElementsOf(unposted);
      assertThat(states()).containsExactly("PARKED");
      assertThat(problems()).last().isEqualTo("UNPOSTED OPEN");
      refused("not-posted", "nothing to unpost", () -> unpost(remittance, 1));
      payments.post(books, remittance);
      assertThat(totals()).containsExactlyElementsOf(unposted);

      postAgain();
      assertThat(totals()).containsExactlyElementsOf(posted);
      assertThat(states()).containsExactly("POSTED");
      payments.post(books, remittance);
      assertThat(totals()).containsExactlyElementsOf(posted);
    }
    assertThat(books.rows("select count(*)::text from journal_entry where kind <> 'CHARGE'"))
        .containsExactly("5");
  }

  @Test
  void aDenialIsUnpostedWithoutAnEntry() {
    payments.claims(books, 1, 15_000);
    UUID remittance = post(0, nothingPaid(1));

    unposted(remittance, 1);

    assertThat(totals()).containsExactly("1100 15000");
    assertThat(states()).containsExactly("PARKED");
    assertThat(books.rows("select cardinality(decided_lines)::text from remit_claim_posting"))
        .containsExactly("0");
  }

  @Test
  void refusedAfterReversal() {
    payments.claims(books, 1, 15_000);
    UUID first = post(0, gv01(1));
    UUID second = post(1, back(gv01(1)), corrected(1, 6_000, 4_000));

    refused("posted-later", "ZZFILE2", () -> unpost(first, 1));
    refused("posted-later", "ZZFILE2", () -> file(first));

    file(second);
    assertThat(states()).containsExactly("POSTED", "UNPOSTED", "UNPOSTED");
    assertThat(totals()).containsExactly("1020 8000", "1200 2000", "4100 5000");
    file(first);
    assertThat(totals()).containsExactly("1100 15000");
  }

  @Test
  void refusedAfterCorrection() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    UUID second = post(1, back(gv01(1)));
    UUID third = post(2, corrected(1, 6_000, 4_000));

    refused("posted-later", "ZZFILE3", () -> unpost(second, 1));
    refused("posted-later", "ZZFILE3", () -> file(second));

    unposted(third, 1);
    unposted(second, 1);
    assertThat(books.balances()).contains("1100 0", "1200 2000");
    assertThat(states()).containsExactly("POSTED", "PARKED", "PARKED");
  }

  @Test
  void aReversalUnderItsCorrectionInOneFileGoesOnlyWithTheFile() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    UUID second = post(1, back(gv01(1)), corrected(1, 6_000, 4_000));

    refused("posted-later", "ZZFILE2", () -> unpost(second, 1));
    file(second);

    assertThat(states()).containsExactly("POSTED", "UNPOSTED", "UNPOSTED");
    assertThat(totals()).containsExactly("1020 8000", "1200 2000", "4100 5000");
  }

  @Test
  void aRightReversalMayFollowAnUnpostedOne() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    UUID second = post(1, back(gv01(1)));
    file(second);

    post(2, back(gv01(1)));

    assertThat(states()).containsExactly("REVERSED", "UNPOSTED", "POSTED");
    assertThat(totals()).containsExactly("1100 15000");
  }

  @Test
  void correctionListedFirst() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    List<String> before = totals();
    UUID second = post(1, corrected(1, 6_000, 4_000), back(gv01(1)));

    file(second);

    assertThat(totals()).containsExactlyElementsOf(before);
    assertThat(states()).containsExactly("POSTED", "UNPOSTED", "UNPOSTED");
  }

  @Test
  void parkedSecondDoesNotBlock() {
    payments.claims(books, 1, 15_000);
    UUID first = post(0, gv01(1));
    post(1, gv01(1));
    assertThat(states()).containsExactly("POSTED", "PARKED");

    unposted(first, 1);

    assertThat(states()).containsExactly("PARKED", "PARKED");
    assertThat(totals()).containsExactly("1020 16000", "1100 15000", "2100 -16000");
  }

  private static PaidClaim held() {
    return claim(
        pcn(1),
        "1",
        line(1, 15_000, 7_500, adjustment("CO", "ZZ099", 5_500), adjustment("PR", "ZZ003", 2_000)));
  }

  @Test
  void cancelledPair() {
    payments.claims(books, 1, 15_000);
    UUID first = post(0, held());
    UUID second = post(1, back(held()));
    assertThat(states()).containsExactly("CANCELLED", "CANCELLED");

    refused("cancelled-pair", "with its file", () -> unpost(first, 1));
    refused("posted-later", "ZZFILE2", () -> file(first));

    file(second);
    assertThat(totals()).containsExactly("1020 7500", "1100 15000", "2100 -7500");
    assertThat(states()).containsExactly("PARKED", "UNPOSTED");
    assertThat(problems()).containsExactly("UNMAPPED_CODE OPEN");

    file(first);
    assertThat(totals()).containsExactly("1100 15000");
    assertThat(problems()).containsExactly("UNMAPPED_CODE SOLVED FILE_UNPOSTED");
  }

  @Test
  void aCancelledPairInOneFileGoesTogether() {
    payments.claims(books, 1, 15_000);
    UUID both = post(0, held(), back(held()));
    assertThat(states()).containsExactly("CANCELLED", "CANCELLED");

    file(both);

    assertThat(totals()).containsExactly("1100 15000");
    assertThat(states()).containsExactly("UNPOSTED", "UNPOSTED");
  }

  @Test
  void acceptedSecondPayment() {
    payments.claims(books, 1, 15_000);
    UUID first = post(0, gv01(1));
    UUID second = post(1, gv01(1));
    solve(WayOut.ACCEPT_OVERPAYMENT);
    refused("posted-later", "ZZFILE2", () -> unpost(first, 1));

    unposted(second, 1);

    assertThat(states()).containsExactly("POSTED", "PARKED");
    assertThat(
            books.rows(
                "select payload #>> '{payload,undecides}' from outbox where type = 'ClaimUnposted'"))
        .containsExactly("false");
    unposted(first, 1);
  }

  @Test
  void fileClosesItsExceptions() {
    payments.claims(books, 1, 15_000);
    UUID remittance = post(0, held());
    String problem = books.rows("select id::text from posting_exception").getFirst();

    file(remittance);

    assertThat(totals()).containsExactly("1100 15000");
    assertThat(problems()).containsExactly("UNMAPPED_CODE SOLVED FILE_UNPOSTED");
    refused(
        "exception-solved",
        "already",
        () ->
            as(
                di,
                () -> {
                  exceptions.solve(
                      UUID.fromString(problem), new Ask(WayOut.RETRY, null, null, List.of(), null));
                  return null;
                }));
    refused("not-posted", "nothing to unpost", () -> file(remittance));
  }

  @Test
  void fileAfterClaimUnpost() {
    payments.claims(books, 2, 15_000);
    UUID remittance = post(0, gv01(1), gv01(2));
    unposted(remittance, 1);

    file(remittance);

    assertThat(totals()).containsExactly("1100 30000");
    assertThat(problems()).containsExactly("UNPOSTED SOLVED FILE_UNPOSTED");
  }

  @Test
  void aFileWithInterestAndACarriedAmountGoesToNothing() {
    payments.claims(books, 1, 15_000);
    UUID remittance = UUID.randomUUID();
    payments.posted(
        books,
        0,
        List.of(gv01(1)),
        new ProviderEntry(
            UUID.randomUUID(), remittance, books.practice, books.payer, "L6", null, -125),
        new ProviderEntry(
            UUID.randomUUID(), remittance, books.practice, books.payer, "FB", null, 500));

    file(remittance);

    assertThat(totals()).containsExactly("1100 15000");
    assertThat(books.rows("select distinct state from provider_adjustment"))
        .containsExactly("UNPOSTED");
  }

  @Test
  void aCarriedAmountThatALaterFileSettledHoldsTheFile() {
    payments.claims(books, 2, 15_000);
    UUID first =
        payments.posted(
            books,
            0,
            List.of(gv01(1)),
            new ProviderEntry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                books.practice,
                books.payer,
                "FB",
                "ZZTRACE",
                -2_000));
    UUID second =
        payments.posted(
            books,
            1,
            List.of(gv01(2)),
            new ProviderEntry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                books.practice,
                books.payer,
                "FB",
                "ZZTRACE",
                2_000));
    books.change(
        "update remit_posting set trace_no = 'ZZFILE2' where remittance_id = '%s'"
            .formatted(second));

    refused("posted-later", "ZZFILE2", () -> file(first));

    file(second);
    file(first);
    assertThat(totals()).containsExactly("1100 30000");
    assertThat(books.balances()).contains("2310 0");
  }

  @Test
  void aCorrectionWaitsWhileItsReversalIsLeaving() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    UUID second = post(1, back(gv01(1)));
    leaving(second);

    post(2, corrected(1, 6_000, 4_000));

    assertThat(states()).containsExactly("REVERSED", "POSTED", "PARKED");
    assertThat(problems()).containsExactly("ALREADY_DECIDED OPEN");
    assertThat(payments.post(books, second)).isEqualTo(State.UNPOSTED);
    balanced();
    assertThat(states()).containsExactly("POSTED", "UNPOSTED", "PARKED");
    assertThat(totals()).containsExactly("1020 14000", "1200 2000", "2100 -6000", "4100 5000");
  }

  @Test
  void nothingIsSolvedOnAClaimThatIsLeaving() {
    payments.claims(books, 1, 15_000);
    UUID first = post(0, gv01(1));
    post(1, gv01(1));
    leaving(first);
    List<String> before = totals();

    refused("file-unposting", "Try again in a moment", () -> solve(WayOut.ACCEPT_OVERPAYMENT));

    assertThat(totals()).containsExactlyElementsOf(before);
    assertThat(payments.post(books, first)).isEqualTo(State.UNPOSTED);
    solve(WayOut.RETRY);
    balanced();
    assertThat(states()).containsExactly("UNPOSTED", "POSTED");
  }

  @Test
  void aMatchedDepositHoldsTheFile() {
    payments.claims(books, 1, 15_000);
    UUID remittance = post(0, gv01(1));
    books.change(
        """
        with bank as (
          insert into deposit
            (tenant_id, practice_id, deposit_date, amount_cents, reference)
          select tenant_id, practice_id, payment_date, total_cents, 'ZZREF'
            from remit_posting returning id)
        update remit_posting set deposit_id = bank.id from bank
        """);

    refused("deposit-matched", "Take the match back", () -> file(remittance));
  }

  @Test
  void aboveTheLimitASecondPersonDecides() {
    payments.claims(books, 1, 100_001);
    UUID remittance =
        post(0, claim(pcn(1), "1", line(1, 100_001, 60_000, adjustment("CO", "ZZ001", 40_001))));
    List<String> before = totals();

    Request request = unpost(remittance, 1).orElseThrow();

    assertThat(request.cents()).isEqualTo(100_001);
    assertThat(totals()).containsExactlyElementsOf(before);
    refused("already-asked", "asked for this already", () -> unpost(remittance, 1));
    refused(
        "same-person",
        "You asked for this",
        () -> as(di, () -> approvals.approve(request.id(), null, MANAGER)));
    as(eve, () -> approvals.approve(request.id(), "Seen", MANAGER));
    assertThat(states()).containsExactly("PARKED");
    refused(
        "request-decided",
        "decided already",
        () -> as(eve, () -> approvals.approve(request.id(), null, MANAGER)));
    balanced();
  }

  @Test
  void upToTheLimitOnePersonIsEnough() {
    payments.claims(books, 1, 100_000);
    UUID remittance =
        post(0, claim(pcn(1), "1", line(1, 100_000, 60_000, adjustment("CO", "ZZ001", 40_000))));

    unposted(remittance, 1);
  }

  @Test
  void theDatabaseRefusesOnePersonForBoth() {
    payments.claims(books, 1, 15_000);
    UUID remittance = post(0, gv01(1));
    as(di, () -> approvals.unpostFile(remittance, WHY));

    assertThatThrownBy(
            () ->
                books.change(
                    """
                    update approval_request
                       set state = 'APPROVED', decided_by = requested_by, decided_at = now()
                    """))
        .hasMessageContaining("approval_request_second_person");
  }

  @Test
  void staleAfterChange() {
    payments.claims(books, 2, 15_000);
    UUID remittance = post(0, gv01(1), gv01(2));
    Request request = as(di, () -> approvals.unpostFile(remittance, WHY));
    unposted(remittance, 1);
    List<String> before = totals();

    Request decided = as(eve, () -> approvals.approve(request.id(), null, MANAGER));

    assertThat(decided.state().name()).isEqualTo("STALE");
    assertThat(totals()).containsExactlyElementsOf(before);
    assertThat(Payments.state(books, remittance)).isEqualTo("POSTED_WITH_EXCEPTIONS");
    file(remittance);
  }

  @Test
  void whatIsRefusedChangesNothingAndMayBeAskedAgain() {
    payments.claims(books, 1, 15_000);
    UUID remittance = post(0, gv01(1));
    Request request = as(di, () -> approvals.unpostFile(remittance, WHY));

    assertThat(
            as(eve, () -> approvals.refuse(request.id(), "This payment is right")).state().name())
        .isEqualTo("REFUSED");

    assertThat(totals()).containsExactly("1020 8000", "1200 2000", "4100 5000");
    file(remittance);
  }

  private List<String> told() {
    return books.rows(
        """
        select concat_ws(' ', type,
                         case when (payload #>> '{payload,restored}')::boolean then 'RESTORED'
                              else payload #>> '{payload,kind}' end,
                         payload #>> '{payload,undecides}', payload #>> '{payload,openCents}')
          from outbox where type in ('ClaimPosted', 'ClaimUnposted') order by seq
        """);
  }

  private void eventsAreRight() {
    assertThat(
            books.rows(
                """
                select payload::text from outbox
                 where type in ('ClaimPosted', 'ClaimUnposted') order by seq
                """))
        .allSatisfy(one -> assertThat(EventContract.faults("cb.ledger.money.v1", one)).isEmpty());
  }

  private String lastFigures() {
    return books
        .rows(
            """
            select ((payload -> 'payload' -> 'lines' -> 0) - 'adjustments')::text
              from outbox where type = 'ClaimPosted' order by seq desc limit 1
            """)
        .getFirst();
  }

  @Test
  void unpostingTellsWhatIsOpenAgain() {
    payments.claims(books, 1, 15_000);
    UUID remittance = post(0, gv01(1));

    unposted(remittance, 1);

    assertThat(told()).containsExactly("ClaimPosted DECISION 0", "ClaimUnposted true 15000");
    assertThat(
            books.rows(
                """
                select jsonb_array_length(payload #> '{payload,claimLineIds}')::text
                  from outbox where type = 'ClaimUnposted'
                """))
        .containsExactly("1");
    eventsAreRight();
  }

  @Test
  void unpostingAReversalGivesTheDecisionBack() {
    for (PaidClaim original : List.of(gv01(1), nothingPaid(1))) {
      books = payments.open();
      payments.claims(books, 1, 15_000);
      post(0, original);
      String figures = lastFigures();
      UUID second = post(1, back(original));

      file(second);

      assertThat(told()).last().asString().startsWith("ClaimPosted RESTORED");
      assertThat(lastFigures()).isEqualTo(figures);
      eventsAreRight();
      assertThat(states().getFirst()).isIn("POSTED", "NO_MONEY");
      assertThat(books.rows("select cardinality(decided_lines)::text from remit_claim_posting"))
          .contains("1");
    }
  }

  @Test
  void theReversalOfAnAcceptedSecondPaymentUnpostedTellsNothing() {
    payments.claims(books, 1, 15_000);
    post(0, gv01(1));
    post(1, gv01(1));
    solve(WayOut.ACCEPT_OVERPAYMENT);
    UUID third = post(2, back(gv01(1)));
    List<String> before = told();

    file(third);

    assertThat(told()).containsExactlyElementsOf(before);
    assertThat(states()).containsExactly("POSTED", "POSTED", "UNPOSTED");
  }

  @Test
  void theBooksHoldWhateverIsUnposted() {
    List<PaidClaim> answers =
        List.of(
            gv01(1), gv01(2), corrected(1, 6_000, 4_000), nothingPaid(1), nothingPaid(2), held());
    int files = 0;
    int claims = 0;
    for (int seed = 0; seed < 40; seed++) {
      Random chance = new Random(seed);
      books = payments.open();
      payments.claims(books, 2, 15_000);
      List<UUID> posted = new java.util.ArrayList<>();
      for (int day = 0; day < 8; day++) {
        int next = chance.nextInt(5);
        if (next < 3 || posted.isEmpty()) {
          posted.add(
              post(
                  day,
                  IntStream.rangeClosed(0, chance.nextInt(3))
                      .mapToObj(at -> answers.get(chance.nextInt(answers.size())))
                      .map(one -> chance.nextBoolean() ? back(one) : one)
                      .toArray(PaidClaim[]::new)));
        } else {
          UUID one = posted.get(chance.nextInt(posted.size()));
          try {
            if (next == 3) {
              file(one);
              posted.remove(one);
              files++;
            } else {
              unposted(one, 1);
              claims++;
            }
          } catch (ErrorResponseException refused) {
            assertThat(refused.getStatusCode().value()).isEqualTo(409);
          }
        }
        balanced();
        assertThat(
                books.rows(
                    """
                    select (select coalesce(sum(balance_cents), 0) from account_balance
                             where account_code = 2100)
                           + (select coalesce(sum(amount_cents), 0) from posting_exception
                               where state = 'OPEN')
                           || ' ' || (select count(*) from account_balance
                                       where account_code in (1100, 1200)
                                         and balance_cents not between 0 and 15000)
                    """))
            .as("money that waits and open parts of sequence %d, day %d", seed, day)
            .containsExactly("0 0");
      }
    }
    assertThat(files).isGreaterThan(10);
    assertThat(claims).isGreaterThan(10);
  }

  @Test
  void aLargeFileIsUndoneInParts() {
    int claims = Unposting.CHUNK + 1;
    payments.claims(books, claims, 15_000);
    UUID remittance = post(0, Payments.many(claims).toArray(PaidClaim[]::new));

    file(remittance);

    assertThat(totals()).containsExactly("1100 " + 15_000L * claims);
  }

  @Test
  void manyClaimsAreUndoneWithAsManyQuestionsAsOne() {
    undoing(1);
    int one = undoing(1);
    int many = undoing(Postings.CHUNK / 2 - 1);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one);
  }

  private int undoing(int claims) {
    books = payments.open();
    payments.claims(books, claims, 15_000);
    post(0, Payments.many(claims).toArray(PaidClaim[]::new));
    UUID second =
        post(1, Payments.many(claims).stream().map(Payments::back).toArray(PaidClaim[]::new));
    leaving(second);
    int count =
        trips.during(() -> assertThat(payments.post(books, second)).isEqualTo(State.UNPOSTED));
    assertThat(totals()).contains("1020 " + 8_000L * claims, "1200 " + 2_000L * claims);
    return count;
  }
}
