package io.claimbuoy.ledger.adapter.out.jdbc;

import static java.util.stream.Collectors.groupingBy;

import io.claimbuoy.ledger.application.PostingStore;
import io.claimbuoy.ledger.domain.posting.OurClaim;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.Role;
import io.claimbuoy.ledger.domain.posting.RoleMap;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcPostingStore implements PostingStore {

  private static final JsonMapper JSON = JsonMapper.shared();

  private record Row(
      String key, UUID claim, UUID payer, UUID encounter, UUID patientAccount, OurLine line) {}

  private record RoleKey(UUID payer, String group, String reason) {}

  private record Codes(List<String> codes) {}

  private final JdbcClient database;
  private final JdbcTemplate batches;

  JdbcPostingStore(JdbcClient database, JdbcTemplate batches) {
    this.database = database;
    this.batches = batches;
  }

  @Override
  public void open(List<Payment> payments, List<ProviderEntry> entries) {
    UUID tenant = tenant();
    batches.batchUpdate(
        """
        insert into remit_posting
          (remittance_id, tenant_id, practice_id, payer_id, trace_no, payment_date, total_cents,
           claim_count)
        values (?, ?, ?, ?, ?, ?, ?, ?) on conflict (remittance_id) do nothing
        """,
        payments.stream()
            .map(
                one ->
                    new Object[] {
                      one.id(),
                      tenant,
                      one.practice(),
                      one.payer(),
                      one.trace(),
                      one.day(),
                      one.totalCents(),
                      one.claimCount()
                    })
            .toList());
    batches.batchUpdate(
        """
        insert into provider_adjustment
          (id, tenant_id, practice_id, remittance_id, payer_id, reason, reference, amount_cents)
        values (?, ?, ?, ?, ?, ?, ?, ?) on conflict (id) do nothing
        """,
        entries.stream()
            .map(
                one ->
                    new Object[] {
                      one.id(),
                      tenant,
                      one.practice(),
                      one.remittance(),
                      one.payer(),
                      one.reason(),
                      one.reference(),
                      one.cents()
                    })
            .toList());
  }

  @Override
  public void stage(List<StagedClaim> claims) {
    database
        .sql(
            """
            with added as (
              insert into remit_claim_posting
                (tenant_id, practice_id, remittance_id, position, pccn, payload)
              select :tenant, practice, remittance, position, payload ->> 'payerClaimNumber', payload
                from unnest(:practices::uuid[], :remittances::uuid[], :positions::integer[],
                            :payloads::jsonb[]) as told (practice, remittance, position, payload)
               order by remittance, position
              on conflict (remittance_id, position) do nothing
              returning remittance_id),
            counted as (
              select remittance_id, count(*) as claims from added group by remittance_id)
            update remit_posting
               set staged = staged + counted.claims
              from counted
             where remit_posting.remittance_id = counted.remittance_id
            """)
        .param("tenant", tenant())
        .param("practices", claims.stream().map(StagedClaim::practice).toArray(UUID[]::new))
        .param("remittances", claims.stream().map(StagedClaim::remittance).toArray(UUID[]::new))
        .param("positions", claims.stream().map(StagedClaim::position).toArray(Integer[]::new))
        .param(
            "payloads",
            claims.stream().map(one -> JSON.writeValueAsString(one.claim())).toArray(String[]::new))
        .update();
  }

  @Override
  public void told(Collection<UUID> remittances) {
    database
        .sql(
            """
            update remit_posting set told_at = now()
             where remittance_id = any(:remittances) and told_at is null
            """)
        .param("remittances", remittances.toArray(UUID[]::new))
        .update();
  }

  @Override
  public List<UUID> ready(Collection<UUID> remittances) {
    return database
        .sql(
            """
            update remit_posting set state = 'POSTING', state_at = now()
             where remittance_id = any(:remittances) and state = 'STAGING'
               and told_at is not null and staged = claim_count
            returning remittance_id
            """)
        .param("remittances", remittances.toArray(UUID[]::new))
        .query(UUID.class)
        .list();
  }

  @Override
  public Optional<Payment> find(UUID remittance) {
    return database
        .sql(
            """
            select remittance_id, practice_id, payer_id, trace_no, payment_date, total_cents,
                   claim_count, state
              from remit_posting where remittance_id = :remittance
            """)
        .param("remittance", remittance)
        .query(
            (row, number) ->
                new Payment(
                    row.getObject("remittance_id", UUID.class),
                    row.getObject("practice_id", UUID.class),
                    row.getObject("payer_id", UUID.class),
                    row.getString("trace_no"),
                    row.getObject("payment_date", LocalDate.class),
                    row.getLong("total_cents"),
                    row.getInt("claim_count"),
                    State.valueOf(row.getString("state"))))
        .optional();
  }

  @Override
  public List<Waiting> waiting(UUID remittance, int after, int most) {
    return database
        .sql(
            """
            select id, position, attempt, payload
              from remit_claim_posting
             where remittance_id = :remittance and state = 'STAGED' and position > :after
             order by position
             limit :most
            """)
        .param("remittance", remittance)
        .param("after", after)
        .param("most", most)
        .query(
            (row, number) ->
                new Waiting(
                    row.getObject("id", UUID.class),
                    row.getInt("position"),
                    row.getInt("attempt"),
                    JSON.readValue(row.getString("payload"), PaidClaim.class)))
        .list();
  }

  @Override
  public void holdClaims(UUID practice, Collection<String> numbers, Collection<UUID> chosen) {
    database
        .sql(
            """
            select count(*)
              from (select pg_advisory_xact_lock_shared(hashtextextended('journal ' || :practice, 0)))
                   as held
            """)
        .param("practice", practice.toString())
        .query(Long.class)
        .single();
    database
        .sql(
            """
            select balance.dim_key
              from account_balance balance
             where balance.account_code = 1100
               and balance.dim_key = any(array(
                     select line.charge_line_id || ':' || claim.payer_id
                       from claim_ref claim
                       join claim_line_ref line on line.claim_id = claim.claim_id
                      where claim.practice_id = :practice
                        and claim.claim_id = any(array(
                              select claim_id from claim_pcn_ref where pcn = any(:numbers)
                              union all select unnest(:chosen::uuid[])))))
             order by balance.dim_key
               for update of balance
            """)
        .param("numbers", numbers.toArray(String[]::new))
        .param("chosen", chosen.toArray(UUID[]::new))
        .param("practice", practice)
        .query(String.class)
        .list();
  }

  @Override
  public boolean isLeaving(UUID claim) {
    return database
        .sql(
            """
            select exists (
              select from remit_claim_posting posting
                join remit_posting file on file.remittance_id = posting.remittance_id
               where posting.claim_id = :claim and file.state = 'UNPOSTING'
                 and posting.state in ('POSTED', 'NO_MONEY', 'REVERSED'))
            """)
        .param("claim", claim)
        .query(Boolean.class)
        .single();
  }

  @Override
  public Map<String, OurClaim> claims(
      UUID practice, Collection<String> numbers, Collection<UUID> chosen) {
    Map<String, List<Row>> rows =
        database
            .sql(
                """
                with wanted as (
                  select pcn as key, claim_id from claim_pcn_ref where pcn = any(:numbers)
                  union all select id::text, id from unnest(:chosen::uuid[]) id)
                select wanted.key, claim.claim_id, claim.payer_id, claim.encounter_id,
                       account.id as patient_account_id, line.claim_line_id, line.charge_line_id,
                       line.line_no, line.code, line.modifiers, line.charge_cents,
                       coalesce(balance.balance_cents, 0) as open_cents, balance.service_date,
                       exists (
                         select from remit_claim_posting decision
                          where decision.claim_id = claim.claim_id
                            and line.charge_line_id = any(decision.decided_lines)
                            and (decision.state in ('POSTED', 'NO_MONEY')
                                 or (decision.state = 'REVERSED' and exists (
                                       select from remit_claim_posting back
                                         join remit_posting file
                                           on file.remittance_id = back.remittance_id
                                        where back.reverses_posting_id = decision.id
                                          and back.state <> 'UNPOSTED'
                                          and file.state = 'UNPOSTING')))) as decided
                  from wanted
                  join claim_ref claim on claim.claim_id = wanted.claim_id
                  join patient_account account on account.patient_id = claim.patient_id
                  join claim_line_ref line on line.claim_id = claim.claim_id
                  left join account_balance balance
                    on balance.account_code = 1100
                   and balance.dim_key = line.charge_line_id || ':' || claim.payer_id
                 where claim.practice_id = :practice
                 order by wanted.key, line.line_no
                """)
            .param("numbers", numbers.toArray(String[]::new))
            .param("chosen", chosen.toArray(UUID[]::new))
            .param("practice", practice)
            .query((row, number) -> row(row))
            .list()
            .stream()
            .collect(groupingBy(Row::key));
    Map<String, OurClaim> claims = new HashMap<>();
    rows.forEach(
        (key, lines) -> {
          if (lines.stream().allMatch(JdbcPostingStore::isCharged)) {
            claims.put(key, claim(lines));
          }
        });
    return claims;
  }

  private static boolean isCharged(Row row) {
    return row.line().serviceDate() != null || row.line().chargeCents() == 0;
  }

  private static OurClaim claim(List<Row> rows) {
    Row head = rows.getFirst();
    return new OurClaim(
        head.claim(),
        head.payer(),
        head.encounter(),
        head.patientAccount(),
        rows.stream().map(Row::line).toList());
  }

  private static Row row(ResultSet row) throws SQLException {
    return new Row(
        row.getString("key"),
        row.getObject("claim_id", UUID.class),
        row.getObject("payer_id", UUID.class),
        row.getObject("encounter_id", UUID.class),
        row.getObject("patient_account_id", UUID.class),
        new OurLine(
            row.getObject("claim_line_id", UUID.class),
            row.getObject("charge_line_id", UUID.class),
            row.getInt("line_no"),
            row.getString("code"),
            Arrays.asList((String[]) row.getArray("modifiers").getArray()),
            row.getLong("charge_cents"),
            row.getLong("open_cents"),
            row.getObject("service_date", LocalDate.class),
            row.getBoolean("decided")));
  }

  @Override
  public RoleMap roles(UUID payer) {
    Map<RoleKey, Role> roles = new HashMap<>();
    database
        .sql(
            """
            select payer_id, group_code, reason_code, role
              from role_map_ref where payer_id is null or payer_id = :payer
            """)
        .param("payer", payer)
        .query(
            row -> {
              roles.put(
                  new RoleKey(
                      row.getObject("payer_id", UUID.class),
                      row.getString("group_code"),
                      row.getString("reason_code")),
                  Role.valueOf(row.getString("role")));
            });
    return (of, group, reason) -> {
      String known = group(group);
      return roles.getOrDefault(
          new RoleKey(of, known, reason),
          roles.getOrDefault(new RoleKey(null, known, reason), Role.UNMAPPED));
    };
  }

  private static String group(String code) {
    return switch (code) {
      case "CO" -> "PROVIDER";
      case "PR" -> "PATIENT";
      case "OA" -> "OTHER_PAYER";
      default -> code;
    };
  }

  @Override
  public void settle(UUID remittance, List<Result> results) {
    int[] changed =
        batches.batchUpdate(
            """
            update remit_claim_posting
               set state = ?, claim_id = ?, entry_id = ?, charge_lines = ?, decided_lines = ?,
                   posted_seq = case when ? then nextval('ledger_order_seq') end
             where id = ? and state = 'STAGED'
            """,
            results.stream()
                .map(
                    one ->
                        new Object[] {
                          one.state().name(),
                          one.claim(),
                          one.entry(),
                          one.chargeLines().toArray(UUID[]::new),
                          one.decidedLines().toArray(UUID[]::new),
                          one.state() == ClaimState.POSTED || one.state() == ClaimState.NO_MONEY,
                          one.id()
                        })
                .toList());
    if (Arrays.stream(changed).anyMatch(rows -> rows != 1)) {
      throw new IllegalStateException("another worker has posted claims of " + remittance);
    }
    long parked = results.stream().filter(one -> one.state() == ClaimState.PARKED).count();
    database
        .sql(
            """
            update remit_posting set posted = posted + :posted, parked = parked + :parked
             where remittance_id = :remittance
            """)
        .param("posted", results.size() - parked)
        .param("parked", parked)
        .param("remittance", remittance)
        .update();
  }

  @Override
  public void park(Payment payment, List<NewException> exceptions) {
    UUID tenant = tenant();
    batches.batchUpdate(
        """
        insert into posting_exception
          (tenant_id, practice_id, remit_claim_posting_id, provider_adjustment_id, remittance_id,
           reason, detail, amount_cents)
        values (?, ?, ?, ?, ?, ?, ?::jsonb, ?)
        """,
        exceptions.stream()
            .map(
                one ->
                    new Object[] {
                      tenant,
                      payment.practice(),
                      one.claimPosting(),
                      one.providerEntry(),
                      payment.id(),
                      one.reason().name(),
                      JSON.writeValueAsString(new Codes(one.codes())),
                      one.cents()
                    })
            .toList());
  }

  @Override
  public List<ProviderEntry> providerEntries(UUID remittance, int most) {
    return database
        .sql(
            """
            select id, remittance_id, practice_id, payer_id, reason, reference, amount_cents
              from provider_adjustment
             where remittance_id = :remittance and entry_id is null
             order by id
             limit :most
            """)
        .param("remittance", remittance)
        .param("most", most)
        .query(JdbcPostingStore::providerEntry)
        .list();
  }

  static ProviderEntry providerEntry(ResultSet row, int number) throws SQLException {
    return new ProviderEntry(
        row.getObject("id", UUID.class),
        row.getObject("remittance_id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("payer_id", UUID.class),
        row.getString("reason"),
        row.getString("reference"),
        row.getLong("amount_cents"));
  }

  @Override
  public State finish(UUID remittance) {
    database
        .sql("select 1 from remit_posting where remittance_id = :remittance for update")
        .param("remittance", remittance)
        .query(Integer.class)
        .optional();
    return database
        .sql(
            """
            update remit_posting
               set state_at = now(),
                   state = case
                     when total_cents <> (
                       select coalesce(sum(amount_cents), 0) from journal_line
                        where remittance_id = :remittance and account_code = 1020)
                       then 'POSTED_WITH_DIFFERENCE'
                     when exists (
                       select from posting_exception
                        where remittance_id = :remittance and state = 'OPEN')
                       then 'POSTED_WITH_EXCEPTIONS'
                     else 'POSTED' end
             where remittance_id = :remittance and state = 'POSTING'
               and posted + parked = claim_count
            returning state
            """)
        .param("remittance", remittance)
        .query(String.class)
        .optional()
        .map(State::valueOf)
        .orElseThrow(
            () -> new IllegalStateException("claims of " + remittance + " are not posted yet"));
  }

  @Override
  public Backlog backlog(Duration patience) {
    return database
        .sql(
            """
            select (select count(*) from posting_exception where state = 'OPEN') as exceptions,
                   (select count(*) from remit_posting
                     where state = 'POSTED_WITH_DIFFERENCE'
                        or (state in ('STAGING', 'POSTING', 'UNPOSTING')
                            and state_at < now() - make_interval(secs => :patience))) as stuck
            """)
        .param("patience", patience.toSeconds())
        .query((row, number) -> new Backlog(row.getLong("exceptions"), row.getLong("stuck")))
        .single();
  }

  @Override
  public Share share(Duration back) {
    return database
        .sql(
            """
            with claims as (
              select coalesce(sum(posted + parked), 0) as decided
                from remit_posting where created_at > now() - make_interval(secs => :back)),
            helped as (
              select count(distinct remit_claim_posting_id) as by_people
                from posting_exception
                join remit_posting using (remittance_id)
               where remit_posting.created_at > now() - make_interval(secs => :back)
                 and (posting_exception.state = 'OPEN' or solved_by is not null))
            select decided, decided - by_people as alone from claims cross join helped
            """)
        .param("back", back.toSeconds())
        .query((row, number) -> new Share(row.getLong("decided"), row.getLong("alone")))
        .single();
  }

  private static UUID tenant() {
    return TenantContext.require().tenant();
  }
}
