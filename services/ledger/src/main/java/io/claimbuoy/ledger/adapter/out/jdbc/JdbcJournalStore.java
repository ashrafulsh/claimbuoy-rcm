package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.JournalStore;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcJournalStore implements JournalStore {

  private record Key(EntryKind kind, Source source) {

    static Key of(JournalEntry entry) {
      return new Key(entry.kind(), entry.source());
    }
  }

  private record Numbered(UUID entry, int no, UUID practice, JournalLine line) {}

  private record Row(
      UUID id,
      UUID practice,
      EntryKind kind,
      LocalDate day,
      Source source,
      UUID reverses,
      String reason,
      JournalLine line) {}

  private final JdbcClient database;
  private final Tracer tracer;

  JdbcJournalStore(JdbcClient database, Tracer tracer) {
    this.database = database;
    this.tracer = tracer;
  }

  @Override
  public Map<Month, Boolean> holdMonths(Collection<Month> from) {
    Map<UUID, LocalDate> earliest =
        from.stream()
            .collect(
                Collectors.toMap(
                    Month::practice,
                    Month::first,
                    (one, other) -> one.isBefore(other) ? one : other,
                    TreeMap::new));
    Map<Month, Boolean> held = new HashMap<>();
    database
        .sql(
            """
            with period as materialized (
              select practice_id, month, state = 'CLOSED' as closed
                from fiscal_period
                join unnest(:practices::uuid[], :months::date[]) as wanted (practice, first)
                  on practice_id = wanted.practice and month >= wanted.first
               order by practice_id, month
                 for share of fiscal_period)
            select period.practice_id, period.month, period.closed
              from unnest(:practices::uuid[]) as wanted (practice)
             cross join lateral pg_advisory_xact_lock_shared(
                     hashtextextended('journal ' || wanted.practice, 0)) as held
              left join period on period.practice_id = wanted.practice
            """)
        .param("practices", earliest.keySet().toArray(UUID[]::new))
        .param("months", texts(earliest.values()))
        .query(
            row -> {
              UUID practice = row.getObject("practice_id", UUID.class);
              if (practice != null) {
                held.put(
                    new Month(practice, row.getObject("month", LocalDate.class)),
                    row.getBoolean("closed"));
              }
            });
    return held;
  }

  @Override
  public void openMonths(Collection<Month> months) {
    database
        .sql(
            """
            insert into fiscal_period (tenant_id, practice_id, month)
            select :tenant, practice, month
              from unnest(:practices::uuid[], :months::date[]) as wanted (practice, month)
             order by practice, month
            on conflict (practice_id, month) do nothing
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("practices", months.stream().map(Month::practice).toArray(UUID[]::new))
        .param("months", texts(months.stream().map(Month::first).toList()))
        .update();
  }

  @Override
  public List<Posted> addEntries(List<Dated> entries) {
    List<JournalEntry> wanted = entries.stream().map(Dated::entry).toList();
    Map<Key, UUID> added = new HashMap<>();
    database
        .sql(
            """
            insert into journal_entry
              (tenant_id, practice_id, kind, effective_on, original_date, source_type, source_id,
               attempt, reverses_entry_id, reason, line_count, actor_id, trace_id)
            select :tenant, practice, kind, day, asked, type, source, attempt, reverses, reason,
                   lines, :actor, :trace
              from unnest(:practices::uuid[], :kinds::text[], :days::date[], :asked::date[],
                          :types::text[], :sources::uuid[], :attempts::integer[],
                          :reverses::uuid[], :reasons::text[], :lines::smallint[]) with ordinality
                   as wanted (practice, kind, day, asked, type, source, attempt, reverses, reason,
                              lines, place)
             order by place
            on conflict on constraint journal_entry_once do nothing
            returning id, kind, source_type, source_id, attempt
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("actor", TenantContext.require().actor())
        .param("trace", trace())
        .param("practices", column(wanted, JournalEntry::practice).toArray(UUID[]::new))
        .param("kinds", column(wanted, entry -> entry.kind().name()).toArray(String[]::new))
        .param("days", texts(entries.stream().map(Dated::day).toList()))
        .param("asked", texts(column(entries, Dated::askedDay)))
        .param(
            "types", column(wanted, entry -> entry.source().type().name()).toArray(String[]::new))
        .param("sources", column(wanted, entry -> entry.source().id()).toArray(UUID[]::new))
        .param(
            "attempts", column(wanted, entry -> entry.source().attempt()).toArray(Integer[]::new))
        .param("reverses", column(wanted, JournalEntry::reverses).toArray(UUID[]::new))
        .param("reasons", column(wanted, JournalEntry::reason).toArray(String[]::new))
        .param("lines", column(wanted, entry -> entry.lines().size()).toArray(Integer[]::new))
        .query(
            row -> {
              added.put(key(row), row.getObject("id", UUID.class));
            });
    Set<Key> fresh = Set.copyOf(added.keySet());
    List<JournalEntry> old =
        wanted.stream().filter(entry -> !fresh.contains(Key.of(entry))).toList();
    if (!old.isEmpty()) {
      added.putAll(known(old));
    }
    return posted(wanted, added, fresh);
  }

  private static List<Posted> posted(
      List<JournalEntry> wanted, Map<Key, UUID> ids, Set<Key> fresh) {
    Set<Key> seen = new HashSet<>();
    return wanted.stream()
        .map(Key::of)
        .map(
            key ->
                new Posted(
                    Objects.requireNonNull(ids.get(key)), seen.add(key) && fresh.contains(key)))
        .toList();
  }

  private Map<Key, UUID> known(List<JournalEntry> entries) {
    Map<Key, UUID> known = new HashMap<>();
    database
        .sql(
            """
            select entry.id, entry.kind, entry.source_type, entry.source_id, entry.attempt
              from unnest(:kinds::text[], :types::text[], :sources::uuid[], :attempts::integer[])
                   as wanted (kind, type, source, attempt)
              join journal_entry entry
                on entry.source_type = wanted.type and entry.source_id = wanted.source
               and entry.kind = wanted.kind and entry.attempt = wanted.attempt
            """)
        .param("kinds", column(entries, entry -> entry.kind().name()).toArray(String[]::new))
        .param(
            "types", column(entries, entry -> entry.source().type().name()).toArray(String[]::new))
        .param("sources", column(entries, entry -> entry.source().id()).toArray(UUID[]::new))
        .param(
            "attempts", column(entries, entry -> entry.source().attempt()).toArray(Integer[]::new))
        .query(
            row -> {
              known.put(key(row), row.getObject("id", UUID.class));
            });
    return known;
  }

  private static Key key(ResultSet row) throws SQLException {
    return new Key(EntryKind.valueOf(row.getString("kind")), source(row));
  }

  private static Source source(ResultSet row) throws SQLException {
    return new Source(
        SourceType.valueOf(row.getString("source_type")),
        row.getObject("source_id", UUID.class),
        row.getInt("attempt"));
  }

  @Override
  public void addLines(Map<UUID, JournalEntry> entries) {
    List<Numbered> lines = new ArrayList<>();
    entries.forEach(
        (id, entry) -> {
          for (int at = 0; at < entry.lines().size(); at++) {
            lines.add(new Numbered(id, at + 1, entry.practice(), entry.lines().get(at)));
          }
        });
    database
        .sql(
            """
            insert into journal_line
              (entry_id, no, tenant_id, practice_id, account_code, amount_cents, charge_line_id,
               encounter_id, claim_id, payer_id, patient_account_id, remittance_id, service_date)
            select entry, no, :tenant, practice, account, cents, charge, encounter, claim, payer,
                   patient, remittance, served
              from unnest(:entries::uuid[], :numbers::smallint[], :practices::uuid[],
                          :accounts::smallint[], :cents::bigint[], :charges::uuid[],
                          :encounters::uuid[], :claims::uuid[], :payers::uuid[], :patients::uuid[],
                          :remittances::uuid[], :served::date[])
                   as line (entry, no, practice, account, cents, charge, encounter, claim, payer,
                            patient, remittance, served)
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("entries", column(lines, Numbered::entry).toArray(UUID[]::new))
        .param("numbers", column(lines, Numbered::no).toArray(Integer[]::new))
        .param("practices", column(lines, Numbered::practice).toArray(UUID[]::new))
        .param(
            "accounts", column(lines, one -> one.line().account().code()).toArray(Integer[]::new))
        .param("cents", column(lines, one -> one.line().cents()).toArray(Long[]::new))
        .param("charges", about(lines, Dimensions::chargeLine))
        .param("encounters", about(lines, Dimensions::encounter))
        .param("claims", about(lines, Dimensions::claim))
        .param("payers", about(lines, Dimensions::payer))
        .param("patients", about(lines, Dimensions::patientAccount))
        .param("remittances", about(lines, Dimensions::remittance))
        .param("served", texts(column(lines, one -> one.line().about().serviceDate())))
        .update();
  }

  @Override
  public void changeBalances(Collection<UUID> entries) {
    database
        .sql(
            """
            insert into account_balance
              (tenant_id, practice_id, account_code, dim_key, charge_line_id, payer_id,
               patient_account_id, service_date, balance_cents)
            select tenant_id, practice_id, account_code, dim_key,
                   case when account_code in (1100, 1200) then charge_line_id end,
                   case when account_code in (1100, 2100, 2300, 2310) then payer_id end,
                   case when account_code in (1200, 2200) then patient_account_id end,
                   case when account_code in (1100, 1200) then service_date end,
                   cents
              from (
                select tenant_id, practice_id, account_code, key.dim_key,
                       min(charge_line_id::text)::uuid as charge_line_id,
                       min(payer_id::text)::uuid as payer_id,
                       min(patient_account_id::text)::uuid as patient_account_id,
                       min(service_date) as service_date,
                       sum(amount_cents)::bigint as cents
                  from journal_line
                 cross join lateral balance_key(
                         account_code, practice_id, charge_line_id, payer_id, patient_account_id)
                       as key (dim_key)
                 where entry_id = any(:entries)
                 group by tenant_id, practice_id, account_code, key.dim_key) changed
             order by account_code, dim_key
            on conflict (tenant_id, account_code, dim_key) do update
              set balance_cents = account_balance.balance_cents + excluded.balance_cents,
                  updated_at = now()
            """)
        .param("entries", entries.toArray(UUID[]::new))
        .update();
  }

  @Override
  public Map<UUID, Posting> entriesOf(SourceType type, EntryKind kind, Collection<UUID> sources) {
    List<Row> rows =
        database
            .sql(
                """
                select entry.id, entry.practice_id, entry.kind, entry.effective_on,
                       entry.source_type, entry.source_id, entry.attempt, entry.reverses_entry_id,
                       entry.reason, line.*
                  from journal_entry entry join journal_line line on line.entry_id = entry.id
                 where entry.source_type = :type and entry.kind = :kind
                   and entry.source_id = any(:sources) and entry.attempt = 1
                 order by entry.id, line.no
                """)
            .param("type", type.name())
            .param("kind", kind.name())
            .param("sources", sources.toArray(UUID[]::new))
            .query((row, number) -> row(row))
            .list();
    Map<UUID, List<Row>> bySource =
        rows.stream()
            .collect(
                Collectors.groupingBy(
                    row -> row.source().id(), LinkedHashMap::new, Collectors.toList()));
    Map<UUID, Posting> found = new HashMap<>();
    bySource.forEach((source, lines) -> found.put(source, posting(lines)));
    return found;
  }

  private static Posting posting(List<Row> rows) {
    Row head = rows.getFirst();
    return new Posting(
        head.id(),
        new JournalEntry(
            head.practice(),
            head.kind(),
            head.day(),
            head.source(),
            head.reverses(),
            head.reason(),
            rows.stream().map(Row::line).toList()));
  }

  private static Row row(ResultSet row) throws SQLException {
    return new Row(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        EntryKind.valueOf(row.getString("kind")),
        row.getObject("effective_on", LocalDate.class),
        source(row),
        row.getObject("reverses_entry_id", UUID.class),
        row.getString("reason"),
        line(row));
  }

  static JournalLine line(ResultSet row) throws SQLException {
    return new JournalLine(
        Account.of(row.getInt("account_code")),
        row.getLong("amount_cents"),
        new Dimensions(
            row.getObject("charge_line_id", UUID.class),
            row.getObject("encounter_id", UUID.class),
            row.getObject("claim_id", UUID.class),
            row.getObject("payer_id", UUID.class),
            row.getObject("patient_account_id", UUID.class),
            row.getObject("remittance_id", UUID.class),
            row.getObject("service_date", LocalDate.class)));
  }

  @Override
  public void holdPractices(Collection<UUID> practices) {
    database
        .sql(
            """
            select count(*)
              from unnest(:practices::uuid[]) as wanted (practice)
             cross join lateral pg_advisory_xact_lock(
                     hashtextextended('journal ' || wanted.practice, 0)) as held
            """)
        .param("practices", practices.stream().sorted().toArray(UUID[]::new))
        .query(Long.class)
        .single();
  }

  @Override
  public Map<UUID, Set<EntryKind>> standing(Collection<UUID> encounters) {
    Map<UUID, Set<EntryKind>> standing = new HashMap<>();
    database
        .sql(
            """
            with own as (
              select entry.source_id as encounter, line.charge_line_id
                from journal_entry entry join journal_line line on line.entry_id = entry.id
               where entry.source_type = 'ENCOUNTER' and entry.kind = 'CHARGE'
                 and entry.source_id = any(:encounters) and line.charge_line_id is not null),
            moved as (
              select own.encounter, entry.id, entry.kind, entry.reverses_entry_id,
                     line.account_code, line.charge_line_id, line.payer_id,
                     line.patient_account_id, line.amount_cents
                from own
                join journal_line line on line.charge_line_id = own.charge_line_id
                join journal_entry entry on entry.id = line.entry_id
               where entry.kind not in ('CHARGE', 'CHARGE_VOID')),
            open as (
              select encounter from moved
               group by encounter, account_code, charge_line_id, payer_id, patient_account_id
              having sum(amount_cents) <> 0)
            select encounter,
                   array_agg(distinct kind) filter (
                     where reverses_entry_id is null
                       and not exists (
                         select from moved later where later.reverses_entry_id = moved.id)) as kinds
              from moved
             where encounter in (select encounter from open)
             group by encounter
            """)
        .param("encounters", encounters.toArray(UUID[]::new))
        .query(
            row -> {
              standing.put(row.getObject("encounter", UUID.class), kinds(row));
            });
    return standing;
  }

  private static Set<EntryKind> kinds(ResultSet row) throws SQLException {
    java.sql.Array kinds = row.getArray("kinds");
    return kinds == null
        ? Set.of()
        : Arrays.stream((String[]) kinds.getArray())
            .map(EntryKind::valueOf)
            .collect(Collectors.toSet());
  }

  private String trace() {
    Span span = tracer.currentSpan();
    return span == null ? null : span.context().traceId();
  }

  private static <T, C> List<C> column(List<T> rows, Function<T, C> value) {
    List<C> column = new ArrayList<>(rows.size());
    rows.forEach(row -> column.add(value.apply(row)));
    return column;
  }

  private static UUID[] about(List<Numbered> lines, Function<Dimensions, UUID> dimension) {
    return column(lines, one -> dimension.apply(one.line().about())).toArray(UUID[]::new);
  }

  private static String[] texts(Collection<LocalDate> days) {
    return days.stream().map(day -> day == null ? null : day.toString()).toArray(String[]::new);
  }
}
