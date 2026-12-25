package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.ContractStore;
import io.claimbuoy.billing.domain.Contract;
import io.claimbuoy.billing.domain.Contract.Head;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.pricing.CodeMatch;
import io.claimbuoy.billing.domain.pricing.Method;
import io.claimbuoy.billing.domain.pricing.PriceTerms;
import io.claimbuoy.billing.domain.pricing.Term;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcContractStore implements ContractStore {

  private record StoredTerm(
      int priority,
      List<String> codes,
      String method,
      UUID schedule,
      String scheduleName,
      boolean scheduleInForce,
      BigDecimal percent,
      Long flat,
      boolean lesser,
      String together) {

    static StoredTerm of(Term term) {
      return switch (term.method()) {
        case Method.FeeSchedule(var schedule, var percent) ->
            of(term, "FEE_SCHEDULE", schedule, percent, null);
        case Method.PercentOfCharge(var percent) ->
            of(term, "PERCENT_OF_CHARGE", null, percent, null);
        case Method.Flat(var cents) -> of(term, "FLAT", null, null, cents);
      };
    }

    private static StoredTerm of(
        Term term, String method, UUID schedule, BigDecimal percent, Long flat) {
      return new StoredTerm(
          term.priority(),
          term.codes().masks(),
          method,
          schedule,
          null,
          false,
          percent,
          flat,
          term.lesserOfCharge(),
          term.reducedTogether());
    }

    Term term() {
      Method how =
          switch (method) {
            case "FEE_SCHEDULE" -> new Method.FeeSchedule(schedule, percent);
            case "PERCENT_OF_CHARGE" -> new Method.PercentOfCharge(percent);
            default -> new Method.Flat(flat);
          };
      return new Term(priority, new CodeMatch(codes), how, lesser, together);
    }
  }

  private static final String HEAD =
      """
      contract.id, practice_id, practice.code as practice_code, payer_id, payer.name as payer_name,
      contract.name, contract.version, lower(contract.effective) as first_day,
      upper(contract.effective) - 1 as last_day, contract.status, contract.revision
      """;
  private static final String FROM =
      """
        from contract join practice on practice.id = practice_id join payer on payer.id = payer_id
      """;
  private static final String TERMS =
      """
      mpr_percents,
      coalesce((
        select jsonb_agg(jsonb_build_object(
                 'priority', priority, 'codes', code_match, 'method', method,
                 'schedule', schedule.id, 'scheduleName', schedule.name || ' ' || schedule.version,
                 'scheduleInForce', coalesce(schedule.effective @> cast(:on as date), false),
                 'percent', trim_scale(percent), 'flat', flat_cents, 'lesser', lesser_of_charge,
                 'together', multiple_procedure_group))
          from contract_term term left join fee_schedule schedule on schedule.id = term.fee_schedule_id
         where term.contract_id = contract.id), '[]')::text as terms
      """;

  private final JdbcClient database;
  private final JsonMapper json;

  JdbcContractStore(JdbcClient database, JsonMapper json) {
    this.database = database;
    this.json = json;
  }

  @Override
  public UUID add(UUID practice, UUID payer, Content content) {
    UUID added =
        database
            .sql(
                """
                insert into contract
                  (tenant_id, practice_id, payer_id, name, version, effective, mpr_percents,
                   created_by)
                select :tenant, :practice, :payer, :name, coalesce(max(version), 0) + 1,
                       daterange(:first, :last, '[]'), :reductions, :actor
                  from contract where practice_id = :practice and payer_id = :payer
                returning id
                """)
            .param("tenant", TenantContext.require().tenant())
            .param("practice", practice)
            .param("payer", payer)
            .param("actor", TenantContext.require().actor())
            .params(columns(content))
            .query(UUID.class)
            .single();
    write(added, content.terms());
    return added;
  }

  @Override
  public Optional<Contract> find(UUID id) {
    return database
        .sql("select " + HEAD + ", " + TERMS + FROM + " where contract.id = :id")
        .param("id", id)
        .param("on", null)
        .query((row, number) -> contract(row))
        .optional();
  }

  @Override
  public void save(UUID id, int revision, Content content) {
    changed(
        database
            .sql(
                """
                update contract
                   set name = :name, effective = daterange(:first, :last, '[]'),
                       mpr_percents = :reductions, revision = revision + 1
                 where id = :id and revision = :revision and status = 'DRAFT'
                """)
            .param("id", id)
            .param("revision", revision)
            .params(columns(content)));
    database.sql("delete from contract_term where contract_id = :id").param("id", id).update();
    write(id, content.terms());
  }

  private void write(UUID contract, List<Term> terms) {
    if (terms.isEmpty()) {
      return;
    }
    database
        .sql(
            """
            insert into contract_term
              (tenant_id, practice_id, contract_id, priority, code_match, method, fee_schedule_id,
               percent, flat_cents, lesser_of_charge, multiple_procedure_group)
            select tenant_id, practice_id, id, priority, codes, method, schedule, percent, flat,
                   lesser, together
              from contract, jsonb_to_recordset(:terms::jsonb) as given
                (priority integer, codes jsonb, method text, schedule uuid, percent numeric,
                 flat bigint, lesser boolean, together text)
             where id = :contract
            """)
        .param("contract", contract)
        .param("terms", json.writeValueAsString(terms.stream().map(StoredTerm::of).toList()))
        .update();
  }

  @Override
  public List<Head> before(UUID practice, UUID payer, UUID last, int most) {
    return database
        .sql(
            "select "
                + HEAD
                + FROM
                + """
                   where (cast(:practice as uuid) is null or practice_id = cast(:practice as uuid))
                     and (cast(:payer as uuid) is null or payer_id = cast(:payer as uuid))
                     and (cast(:last as uuid) is null or contract.id < cast(:last as uuid))
                   order by contract.id desc limit :most
                  """)
        .param("practice", Objects.toString(practice, null))
        .param("payer", Objects.toString(payer, null))
        .param("last", Objects.toString(last, null))
        .param("most", most)
        .query((row, number) -> head(row))
        .list();
  }

  @Override
  public void lock(UUID practice, UUID payer) {
    database
        .sql("select pg_advisory_xact_lock(hashtextextended(:lock, 0))::text")
        .param("lock", "contract " + practice + " " + payer)
        .query(String.class)
        .single();
  }

  @Override
  public boolean wouldSplitAnother(UUID id) {
    return database
        .sql(
            """
            select exists (
              select 1 from contract old join contract fresh using (practice_id, payer_id)
               where fresh.id = :id and old.status = 'ACTIVE'
                 and lower(old.effective) < lower(fresh.effective)
                 and not upper_inf(fresh.effective)
                 and (upper_inf(old.effective) or upper(old.effective) > upper(fresh.effective)))
            """)
        .param("id", id)
        .query(Boolean.class)
        .single();
  }

  @Override
  public List<GivenWay> giveWayTo(UUID id) {
    return database
        .sql(
            """
            update contract other
               set status = case when other.effective <@ fresh.effective then 'ENDED'
                                 else 'ACTIVE' end,
                   effective = case when other.effective <@ fresh.effective then other.effective
                                    else other.effective - fresh.effective end,
                   revision = other.revision + 1
              from contract fresh
             where fresh.id = :id and other.id in (
               select old.id from contract old
                where old.practice_id = fresh.practice_id and old.payer_id = fresh.payer_id
                  and old.status = 'ACTIVE' and old.effective && fresh.effective
                limit 200)
            returning other.id, new.status,
                      lower(old.effective) as old_first, upper(old.effective) - 1 as old_last,
                      lower(new.effective) as new_first, upper(new.effective) - 1 as new_last
            """)
        .param("id", id)
        .query(
            (row, number) ->
                new GivenWay(
                    row.getObject("id", UUID.class),
                    days(row, "old_first", "old_last"),
                    days(row, "new_first", "new_last"),
                    Contract.Status.valueOf(row.getString("status"))))
        .list();
  }

  @Override
  public void activate(UUID id, int revision) {
    changed(
        database
            .sql(
                """
                update contract set status = 'ACTIVE', revision = revision + 1
                 where id = :id and revision = :revision and status = 'DRAFT'
                """)
            .param("id", id)
            .param("revision", revision));
  }

  @Override
  public void end(UUID id, int revision, LocalDate last) {
    changed(
        database
            .sql(
                """
                update contract
                   set effective = daterange(lower(effective), :last, '[]'), revision = revision + 1
                 where id = :id and revision = :revision and status = 'ACTIVE'
                """)
            .param("id", id)
            .param("revision", revision)
            .param("last", last));
  }

  @Override
  public Optional<InForce> inForce(UUID practice, UUID payer, LocalDate on) {
    return database
        .sql(
            "select contract.id, name, version, "
                + TERMS
                + """
                   from contract
                  where practice_id = :practice and payer_id = :payer and status = 'ACTIVE'
                    and effective @> :on
                """)
        .param("practice", practice)
        .param("payer", payer)
        .param("on", on)
        .query(
            (row, number) -> {
              List<StoredTerm> terms = terms(row);
              return new InForce(
                  priceTerms(row, terms),
                  terms.stream()
                      .filter(StoredTerm::scheduleInForce)
                      .map(StoredTerm::schedule)
                      .collect(Collectors.toSet()));
            })
        .optional();
  }

  private static Map<String, Object> columns(Content content) {
    Map<String, Object> columns = new HashMap<>();
    columns.put("name", content.name());
    columns.put("first", content.effective().first());
    columns.put("last", content.effective().last());
    columns.put("reductions", content.reductions().toArray(BigDecimal[]::new));
    return columns;
  }

  private static void changed(JdbcClient.StatementSpec statement) {
    if (statement.update() == 0) {
      throw new OptimisticLockingFailureException("the contract was changed");
    }
  }

  private Contract contract(ResultSet row) throws SQLException {
    List<StoredTerm> terms = terms(row);
    return new Contract(
        head(row),
        priceTerms(row, terms),
        terms.stream()
            .filter(term -> term.schedule() != null)
            .collect(
                Collectors.toMap(
                    StoredTerm::schedule, StoredTerm::scheduleName, (one, same) -> one)));
  }

  private List<StoredTerm> terms(ResultSet row) throws SQLException {
    return List.of(json.readValue(row.getString("terms"), StoredTerm[].class));
  }

  private static PriceTerms priceTerms(ResultSet row, List<StoredTerm> terms) throws SQLException {
    return new PriceTerms(
        row.getObject("id", UUID.class),
        row.getString("name"),
        row.getInt("version"),
        Stream.of((BigDecimal[]) row.getArray("mpr_percents").getArray())
            .map(BigDecimal::stripTrailingZeros)
            .toList(),
        terms.stream().map(StoredTerm::term).toList());
  }

  private static Days days(ResultSet row, String first, String last) throws SQLException {
    return new Days(row.getObject(first, LocalDate.class), row.getObject(last, LocalDate.class));
  }

  private static Head head(ResultSet row) throws SQLException {
    return new Head(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getString("practice_code"),
        row.getObject("payer_id", UUID.class),
        row.getString("payer_name"),
        row.getString("name"),
        row.getInt("version"),
        days(row, "first_day", "last_day"),
        Contract.Status.valueOf(row.getString("status")),
        row.getInt("revision"));
  }
}
