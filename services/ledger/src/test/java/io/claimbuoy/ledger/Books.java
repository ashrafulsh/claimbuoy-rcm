package io.claimbuoy.ledger;

import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.application.JournalStore.Posted;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.ChargedVisit;
import io.claimbuoy.ledger.domain.ChargedVisit.ChargedLine;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

final class Books {

  static final LocalDate DAY = LocalDate.of(2026, 12, 20);

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Journal journal;
  final UUID tenant = UUID.randomUUID();
  final UUID payer = UUID.randomUUID();
  final UUID practice;

  Books(JdbcClient database, TransactionTemplate transaction, Journal journal) {
    this.database = database;
    this.transaction = transaction;
    this.journal = journal;
    this.practice = practice("QFP");
  }

  UUID practice(String code) {
    UUID id = UUID.randomUUID();
    inside(
        () ->
            database
                .sql(
                    """
                    with tenant as (
                      insert into tenant_ref (tenant_id) values (:tenant) on conflict do nothing),
                    chain as (
                      insert into audit_chain_head (tenant_id) values (:tenant)
                      on conflict do nothing)
                    insert into practice_ref
                      (practice_id, tenant_id, code, name, npi, time_zone, version)
                    values (:id, :tenant, :code, 'Quill Family Practice', '9000000015',
                            'America/Chicago', 0)
                    """)
                .param("tenant", tenant)
                .param("id", id)
                .param("code", code)
                .update());
    return id;
  }

  UUID patient() {
    UUID patient = UUID.randomUUID();
    inside(
        () ->
            database
                .sql(
                    """
                    insert into patient_account
                      (tenant_id, practice_id, patient_id, number, status, version)
                    values (?, ?, ?, 'P00000001', 'ACTIVE', 0)
                    """)
                .params(tenant, practice, patient)
                .update());
    return patient;
  }

  static List<ChargedLine> lines(long... cents) {
    return IntStream.range(0, cents.length)
        .mapToObj(at -> new ChargedLine(UUID.randomUUID(), cents[at]))
        .toList();
  }

  ChargedVisit visit(long... cents) {
    return new ChargedVisit(UUID.randomUUID(), practice, payer, null, DAY, lines(cents));
  }

  JournalEntry charge(long... cents) {
    return visit(cents).entry(DAY);
  }

  JournalEntry move(EntryKind kind, UUID line, Account from, Account to, long cents, UUID patient) {
    return move(kind, line, from, to, cents, patient, payer);
  }

  JournalEntry move(
      EntryKind kind,
      UUID line,
      Account from,
      Account to,
      long cents,
      UUID patient,
      UUID nextPayer) {
    Dimensions about =
        new Dimensions(line, UUID.randomUUID(), UUID.randomUUID(), payer, patient, null, DAY);
    Dimensions next =
        new Dimensions(line, about.encounter(), about.claim(), nextPayer, patient, null, DAY);
    return new JournalEntry(
        practice,
        kind,
        DAY,
        new Source(SourceType.ENCOUNTER, UUID.randomUUID(), 1),
        null,
        null,
        List.of(new JournalLine(from, -cents, about), new JournalLine(to, cents, next)));
  }

  List<Posted> post(JournalEntry... entries) {
    return inside(() -> journal.post(List.of(entries)));
  }

  UUID postOne(JournalEntry entry) {
    return post(entry).getFirst().id();
  }

  List<String> lines() {
    return rows(
        """
        select account_code || ' ' || amount_cents from journal_line order by entry_id, no
        """);
  }

  List<String> balances() {
    return rows(
        """
        select account_code || ' ' || balance_cents from account_balance
         order by account_code, dim_key
        """);
  }

  long difference() {
    return inside(
        () ->
            database
                .sql(
                    """
                    with journal as (
                      select account_code,
                             balance_key(account_code, practice_id, charge_line_id, payer_id,
                                         patient_account_id) as dim_key,
                             sum(amount_cents) as cents
                        from journal_line group by 1, 2)
                    select coalesce(sum(abs(coalesce(cents, 0) - coalesce(balance_cents, 0))), 0)
                      from journal full join account_balance using (account_code, dim_key)
                    """)
                .query(Long.class)
                .single());
  }

  List<String> rows(String query) {
    return inside(() -> database.sql(query).query(String.class).list());
  }

  int change(String statement) {
    return inside(() -> database.sql(statement).update());
  }

  <T> T inside(Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        TenantScope.wholeTenant(tenant), () -> transaction.execute(status -> work.get()));
  }
}
