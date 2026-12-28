package io.claimbuoy.ledger;

import static org.awaitility.Awaitility.await;

import io.claimbuoy.ledger.adapter.in.batch.RemitPosting;
import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.application.PostingStore;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.application.PostingStore.StagedClaim;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.application.Postings;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@TestComponent
class Payments {

  static final LocalDate PAID_ON = LocalDate.of(2026, 12, 23);

  static final class PowerCut extends RuntimeException {
    PowerCut() {
      super("the power is cut");
    }
  }

  @TestComponent
  static class Breaker implements BeanPostProcessor {

    private final Map<String, AtomicInteger> before = new ConcurrentHashMap<>();

    void cutAt(String step, int time) {
      before.put(step, new AtomicInteger(time));
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
      return bean instanceof PostingStore store
          ? Proxy.newProxyInstance(
              PostingStore.class.getClassLoader(),
              new Class<?>[] {PostingStore.class},
              (proxy, method, arguments) -> {
                AtomicInteger left = before.get(method.getName());
                if (left != null && left.decrementAndGet() == 0) {
                  throw new PowerCut();
                }
                try {
                  return method.invoke(store, arguments);
                } catch (InvocationTargetException failed) {
                  throw failed.getCause();
                }
              })
          : bean;
    }
  }

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Journal journal;
  private final Postings postings;
  private final RemitPosting posting;

  Payments(
      JdbcClient database,
      TransactionTemplate transaction,
      Journal journal,
      Postings postings,
      RemitPosting posting) {
    this.database = database;
    this.transaction = transaction;
    this.journal = journal;
    this.postings = postings;
    this.posting = posting;
  }

  Books open() {
    Books books = new Books(database, transaction, journal);
    role(books, "PROVIDER", "ZZ001", "CONTRACTUAL");
    role(books, "PATIENT", "ZZ003", "PATIENT_COINSURANCE");
    role(books, "PROVIDER", "ZZ010", "DENIAL");
    return books;
  }

  void role(Books books, String group, String reason, String role) {
    books.inside(
        () ->
            database
                .sql(
                    """
                    insert into role_map_ref (id, tenant_id, group_code, reason_code, role, version)
                    values (?, ?, ?, ?, ?, 0)
                    """)
                .params(UUID.randomUUID(), books.tenant, group, reason, role)
                .update());
  }

  static String pcn(int number) {
    return "PCN" + number;
  }

  void claims(Books books, int count, long... cents) {
    books.inside(
        () -> {
          journal.post(charges(books, count, cents));
          return database
              .sql(
                  """
                  with visit as (
                    select entry.source_id as encounter, row_number() over (order by entry.id) as n,
                           uuidv7() as claim, uuidv7() as patient
                      from journal_entry entry
                     where entry.kind = 'CHARGE'),
                  account as (
                    insert into patient_account
                      (tenant_id, practice_id, patient_id, number, status, version)
                    select :tenant, :practice, patient, 'P' || n, 'ACTIVE', 0 from visit),
                  claim as (
                    insert into claim_ref
                      (claim_id, tenant_id, practice_id, payer_id, encounter_id, patient_id, order_no)
                    select claim, :tenant, :practice, :payer, encounter, patient, 1 from visit),
                  line as (
                    insert into claim_line_ref
                      (claim_line_id, tenant_id, practice_id, claim_id, charge_line_id, line_no, code,
                       charge_cents)
                    select uuidv7(), :tenant, :practice, visit.claim, line.charge_line_id,
                           row_number() over (partition by visit.claim order by line.no),
                           'ZZ10' || row_number() over (partition by visit.claim order by line.no),
                           line.amount_cents
                      from visit
                      join journal_entry entry on entry.source_id = visit.encounter
                      join journal_line line on line.entry_id = entry.id and line.account_code = 1100)
                  insert into claim_pcn_ref (tenant_id, pcn, practice_id, claim_id, seq, frequency)
                  select :tenant, 'PCN' || n, :practice, claim, 1, '1' from visit
                  """)
              .param("tenant", books.tenant)
              .param("practice", books.practice)
              .param("payer", books.payer)
              .update();
        });
  }

  private static List<JournalEntry> charges(Books books, int count, long... cents) {
    return IntStream.range(0, count).mapToObj(at -> books.charge(cents)).toList();
  }

  static Adjustment adjustment(String group, String reason, long cents) {
    return new Adjustment(group, reason, cents);
  }

  static PaidLine line(int no, long charge, long paid, Adjustment... adjustments) {
    return new PaidLine(no, null, "ZZ10" + no, List.of(), charge, paid, List.of(adjustments));
  }

  static PaidClaim claim(String pcn, String status, PaidLine... lines) {
    return new PaidClaim(
        pcn,
        "PAYER-" + pcn,
        status,
        List.of(lines).stream().mapToLong(PaidLine::chargeCents).sum(),
        List.of(lines).stream().mapToLong(PaidLine::paidCents).sum(),
        false,
        List.of(),
        List.of(lines));
  }

  static PaidClaim gv01(int number) {
    return claim(
        pcn(number),
        "1",
        line(1, 15_000, 8_000, adjustment("CO", "ZZ001", 5_000), adjustment("PR", "ZZ003", 2_000)));
  }

  static PaidClaim nothingPaid(int number) {
    return claim(pcn(number), "4", line(1, 15_000, 0, adjustment("CO", "ZZ010", 15_000)));
  }

  static PaidClaim broken(int number) {
    PaidClaim good = gv01(number);
    return new PaidClaim(
        good.pcn(),
        good.payerClaimNumber(),
        good.status(),
        good.chargeCents(),
        good.paidCents(),
        false,
        List.of(),
        List.of(
            line(
                1,
                15_000,
                8_000,
                adjustment("CO", "ZZ001", Long.MAX_VALUE),
                adjustment("CO", "ZZ001", Long.MAX_VALUE))));
  }

  static PaidClaim back(PaidClaim claim) {
    return new PaidClaim(
        claim.pcn(),
        claim.payerClaimNumber(),
        "22",
        -claim.chargeCents(),
        -claim.paidCents(),
        claim.held(),
        opposite(claim.adjustments()),
        claim.lines().stream()
            .map(
                one ->
                    new PaidLine(
                        one.lineNumber(),
                        one.lineRef(),
                        one.code(),
                        one.modifiers(),
                        -one.chargeCents(),
                        -one.paidCents(),
                        opposite(one.adjustments())))
            .toList());
  }

  private static List<Adjustment> opposite(List<Adjustment> all) {
    return all.stream()
        .map(one -> adjustment(one.group(), one.reason(), -one.amountCents()))
        .toList();
  }

  static PaidClaim corrected(int number, long paid, long patient) {
    return claim(
        pcn(number),
        "1",
        line(
            1, 15_000, paid, adjustment("CO", "ZZ001", 5_000), adjustment("PR", "ZZ003", patient)));
  }

  UUID waiting(Books books, int day, List<PaidClaim> claims, ProviderEntry... entries) {
    UUID remittance = entries.length == 0 ? UUID.randomUUID() : entries[0].remittance();
    long total =
        claims.stream().mapToLong(PaidClaim::paidCents).sum()
            - List.of(entries).stream().mapToLong(ProviderEntry::cents).sum();
    stage(books, remittance, PAID_ON.plusDays(day), total, claims, Set.of(), entries);
    books.change(
        "update remit_posting set state = 'POSTING', told_at = now() where remittance_id = '%s'"
            .formatted(remittance));
    return remittance;
  }

  UUID posted(Books books, int day, List<PaidClaim> claims, ProviderEntry... entries) {
    UUID remittance = waiting(books, day, claims, entries);
    State state = post(books, remittance);
    if (state == State.POSTED_WITH_DIFFERENCE) {
      throw new AssertionError("the cash of the journal is not the payment");
    }
    return remittance;
  }

  static List<PaidClaim> many(int count) {
    return IntStream.rangeClosed(1, count).mapToObj(Payments::gv01).toList();
  }

  UUID stage(Books books, List<PaidClaim> claims, ProviderEntry... entries) {
    return stage(books, claims.stream().mapToLong(PaidClaim::paidCents).sum(), claims, entries);
  }

  UUID stage(Books books, long total, List<PaidClaim> claims, ProviderEntry... entries) {
    UUID remittance = entries.length == 0 ? UUID.randomUUID() : entries[0].remittance();
    stage(books, remittance, PAID_ON, total, claims, Set.of(remittance), entries);
    return remittance;
  }

  UUID stage(Books books, LocalDate day, List<PaidClaim> claims) {
    UUID remittance = UUID.randomUUID();
    long total = claims.stream().mapToLong(PaidClaim::paidCents).sum();
    stage(books, remittance, day, total, claims, Set.of(remittance));
    return remittance;
  }

  private void stage(
      Books books,
      UUID remittance,
      LocalDate day,
      long total,
      List<PaidClaim> claims,
      Set<UUID> told,
      ProviderEntry... entries) {
    books.inside(
        () -> {
          postings.stage(
              List.of(
                  new Payment(
                      remittance,
                      books.practice,
                      books.payer,
                      "ZZTRACE",
                      day,
                      total,
                      claims.size(),
                      State.STAGING)),
              List.of(entries),
              IntStream.range(0, claims.size())
                  .mapToObj(
                      at -> new StagedClaim(remittance, books.practice, at + 1, claims.get(at)))
                  .toList(),
              told);
          return null;
        });
  }

  UUID stageSilently(Books books, List<PaidClaim> claims) {
    UUID remittance = UUID.randomUUID();
    long total = claims.stream().mapToLong(PaidClaim::paidCents).sum();
    stage(books, remittance, PAID_ON, total, claims, Set.of());
    books.change("update remit_posting set state = 'POSTING', told_at = now()");
    return remittance;
  }

  State post(Books books, UUID remittance) {
    return TenantContext.<State, RuntimeException>call(
        TenantScope.wholeTenant(books.tenant), () -> posting.post(remittance));
  }

  void untilSettled(Books books, UUID remittance, State state) {
    await()
        .atMost(Duration.ofSeconds(90))
        .until(() -> state(books, remittance).equals(state.name()));
  }

  static String state(Books books, UUID remittance) {
    return books
        .rows("select state from remit_posting where remittance_id = '" + remittance + "'")
        .getFirst();
  }

  static List<String> sums(Books books) {
    return books.rows(
        """
        select account_code || ' ' || sum(amount_cents)
          from journal_line line join journal_entry entry on entry.id = line.entry_id
         where entry.kind <> 'CHARGE'
         group by account_code order by account_code
        """);
  }

  static List<String> reasons(Books books) {
    return books.rows(
        """
        select reason || ' ' || amount_cents || ' ' || (detail -> 'codes')::text
          from posting_exception order by reason, amount_cents
        """);
  }
}
