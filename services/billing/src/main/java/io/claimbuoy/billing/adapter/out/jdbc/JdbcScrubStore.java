package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.EncounterStore.Place;
import io.claimbuoy.billing.application.ScrubStore;
import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.ChargeNote;
import io.claimbuoy.billing.domain.ChargeNote.Pair;
import io.claimbuoy.billing.domain.ChargeNote.UnitLimit;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.PayerRule;
import io.claimbuoy.billing.domain.scrub.Field;
import io.claimbuoy.billing.domain.scrub.ScrubFacts;
import io.claimbuoy.billing.domain.scrub.ScrubRule;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.CoveredBy;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcScrubStore implements ScrubStore {

  private record Line(
      String code, List<String> modifiers, int units, long cents, List<Integer> pointers) {}

  private record Row(
      UUID rule,
      String code,
      String severity,
      Integer line,
      Map<String, Object> inputs,
      String message) {}

  private static final class Lists {

    private final Set<String> services = new HashSet<>();
    private final Set<String> diagnoses = new HashSet<>();
    private final List<UnitLimit> limits = new ArrayList<>();
    private final List<Pair> pairs = new ArrayList<>();
    private final List<AuthNeed.Granted> granted = new ArrayList<>();
    private final Set<Integer> duplicates = new HashSet<>();
  }

  private static final String CODES =
      """
      with visit as (
        select id, service_date as day from encounter where id = any(:ids)),
      sets as (
        select id, kind, effective from code_set
         where status = 'ACTIVE' and kind in ('PROCEDURE', 'DIAGNOSIS', 'UNIT_EDIT', 'PAIR_EDIT')),
      line as (
        select distinct visit.id as visit, visit.day, charge_line.code
          from visit join charge_line on charge_line.encounter_id = visit.id)
      select line.visit, 'SERVICE' as fact, line.code, null as other, null::int as most,
             false as flag
        from line join sets on sets.kind = 'PROCEDURE' and sets.effective @> line.day
        join code_entry entry on entry.code_set_id = sets.id and entry.code = line.code
         and entry.effective @> line.day
      union
      select visit.id, 'DIAGNOSIS', diagnosis.code, null, null, false
        from visit join encounter_diagnosis diagnosis on diagnosis.encounter_id = visit.id
        join sets on sets.kind = 'DIAGNOSIS' and sets.effective @> visit.day
        join code_entry entry on entry.code_set_id = sets.id and entry.code = diagnosis.code
         and entry.effective @> visit.day
      union
      select line.visit, 'LIMIT', edit.code, null, edit.max_units, edit.basis = 'DAY'
        from line join sets on sets.kind = 'UNIT_EDIT' and sets.effective @> line.day
        join code_unit_edit edit on edit.code_set_id = sets.id and edit.code = line.code
      union all
      select first.visit, 'PAIR', edit.column_one, edit.column_two, null,
             bool_and(edit.modifier_allowed)
        from line first join line second on second.visit = first.visit
        join sets on sets.kind = 'PAIR_EDIT' and sets.effective @> first.day
        join code_pair_edit edit on edit.code_set_id = sets.id and edit.column_one = first.code
         and edit.column_two = second.code and edit.effective @> first.day
       group by first.visit, edit.column_one, edit.column_two
       order by 1, 2, 3, 4
      """;

  private static final String GRANTS =
      """
      select visit.id as visit, known.id, line.code, line.approved_units,
             line.used_units - coalesce((
               select sum(own.units) from charge_line own
                where own.encounter_id = visit.id and own.prior_auth_line_id = line.id), 0)
               as used_units,
             lower(line.valid) as first_day, upper(line.valid) - 1 as last_day
        from encounter visit
        join lateral (
          select id from coverage known
           where known.patient_id = visit.patient_id
             and (known.id = visit.coverage_id
                  or visit.state = 'OPEN' and known.status = 'ACTIVE'
                     and known.effective @> visit.service_date)
           order by known.order_no limit 1) cover on true
        join prior_auth known on known.coverage_id = cover.id
         and known.state in ('APPROVED', 'PARTIAL', 'EXPIRED', 'USED_UP')
        join prior_auth_line line on line.prior_auth_id = known.id and line.valid is not null
         and line.code in (select code from charge_line where encounter_id = visit.id)
       where visit.id = any(:ids)
       order by visit.id, known.id desc
      """;

  private static final String DUPLICATES =
      """
      select distinct visit.id as visit, line.line_no
        from encounter visit
        join charge_line line on line.encounter_id = visit.id
        join encounter other on other.patient_id = visit.patient_id and other.id <> visit.id
         and other.provider_id = visit.provider_id and other.service_date = visit.service_date
         and other.state <> 'VOIDED'
        join charge_line same on same.encounter_id = other.id and same.code = line.code
         and same.modifiers <@ line.modifiers and line.modifiers <@ same.modifiers
       where visit.id = any(:ids)
      """;

  private static final String RUN =
      """
      select run.*, visit.patient_id,
             (select coalesce(jsonb_agg(
                       jsonb_build_object(
                         'id', found.id, 'code', found.code, 'name', coalesce(rule.name, 'File'),
                         'severity', found.severity, 'lineNo', found.line_no,
                         'inputs', found.inputs, 'message', found.message,
                         'fix', coalesce(rule.fix_text, 'Correct it, then check again.'),
                         'target', coalesce(rule.target, found.inputs ->> 'target'), 'isOverridden', found.state = 'OVERRIDDEN',
                         'overrideReason', found.override_reason)
                       order by found.code, found.line_no, found.message), '[]')
                from scrub_finding found left join scrub_rule rule on rule.id = found.rule_id
               where found.scrub_run_id = run.id)::text as findings
        from scrub_run run join encounter visit on visit.id = run.encounter_id
      """;

  private final JdbcClient database;
  private final PersonalData personal;
  private final JsonMapper json;

  JdbcScrubStore(JdbcClient database, PersonalData personal, JsonMapper json) {
    this.database = database;
    this.personal = personal;
    this.json = json;
  }

  @Override
  public Optional<ScrubFacts> hold(UUID encounter) {
    return database
            .sql("select id from encounter where id = :id for no key update")
            .param("id", encounter)
            .query(UUID.class)
            .optional()
            .isEmpty()
        ? Optional.empty()
        : facts(List.of(encounter)).stream().findFirst();
  }

  @Override
  public List<ScrubFacts> facts(List<UUID> encounters) {
    UUID[] ids = encounters.toArray(UUID[]::new);
    Map<UUID, Lists> lists = new HashMap<>();
    Function<UUID, Lists> of = visit -> lists.computeIfAbsent(visit, key -> new Lists());
    database
        .sql(CODES)
        .param("ids", ids)
        .query(
            row -> {
              code(row, of.apply(row.getObject("visit", UUID.class)));
            });
    database
        .sql(GRANTS)
        .param("ids", ids)
        .query(
            row -> {
              of.apply(row.getObject("visit", UUID.class)).granted.add(granted(row));
            });
    database
        .sql(DUPLICATES)
        .param("ids", ids)
        .query(
            row -> {
              of.apply(row.getObject("visit", UUID.class)).duplicates.add(row.getInt(2) - 1);
            });
    return database
        .sql(
            """
      select visit.id, visit.practice_id, visit.state, visit.service_date, visit.place_of_service,
             practice.code as practice, practice.time_zone, provider.npi, provider.taxonomy,
             patient.id as patient_id, patient.birth_date_enc,
             patient.address_enc is not null as has_address,
             cover.order_no, cover.relationship, payer.electronic_id, payer.kind,
             rule.filing_unit, rule.filing_value, rule.auth_required_masks,
             (select min(abs(seen.on_date - visit.service_date)) from eligibility_check seen
               where seen.coverage_id = cover.id and seen.state = 'ACTIVE') as eligibility_days,
             array(select code from encounter_diagnosis
                    where encounter_id = visit.id order by position) as diagnoses,
             (select coalesce(jsonb_agg(
                       jsonb_build_object('code', code, 'modifiers', modifiers, 'units', units,
                                          'cents', charge_cents, 'pointers', pointers)
                       order by line_no), '[]')
                from charge_line where encounter_id = visit.id)::text as lines
        from encounter visit
        join practice on practice.id = visit.practice_id
        join provider on provider.id = visit.provider_id
        join patient on patient.id = visit.patient_id
        left join lateral (
          select * from coverage known
           where known.patient_id = visit.patient_id
             and (known.id = visit.coverage_id
                  or visit.state = 'OPEN' and known.status = 'ACTIVE'
                     and known.effective @> visit.service_date)
           order by known.order_no limit 1) cover on true
        left join payer on payer.id = cover.payer_id
        left join payer_rule rule
          on rule.payer_id = cover.payer_id and rule.effective @> visit.service_date
       where visit.id = any(:ids)
       order by visit.id
      """)
        .param("ids", ids)
        .query((row, number) -> facts(row, of.apply(row.getObject("id", UUID.class))))
        .list();
  }

  private static void code(ResultSet row, Lists lists) throws SQLException {
    String code = row.getString("code");
    switch (row.getString("fact")) {
      case "SERVICE" -> lists.services.add(code);
      case "DIAGNOSIS" -> lists.diagnoses.add(code);
      case "LIMIT" ->
          lists.limits.add(new UnitLimit(code, row.getInt("most"), row.getBoolean("flag")));
      default -> lists.pairs.add(new Pair(code, row.getString("other"), row.getBoolean("flag")));
    }
  }

  private static AuthNeed.Granted granted(ResultSet row) throws SQLException {
    return new AuthNeed.Granted(
        row.getObject("id", UUID.class),
        row.getString("code"),
        row.getInt("approved_units"),
        row.getInt("used_units"),
        new Days(
            row.getObject("first_day", LocalDate.class),
            row.getObject("last_day", LocalDate.class)));
  }

  private ScrubFacts facts(ResultSet row, Lists lists) throws SQLException {
    String payer = row.getString("electronic_id");
    String unit = row.getString("filing_unit");
    Array masks = row.getArray("auth_required_masks");
    return new ScrubFacts(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        Encounter.State.valueOf(row.getString("state")),
        row.getString("practice"),
        ZoneId.of(row.getString("time_zone")),
        row.getString("npi"),
        row.getString("taxonomy"),
        personal.open(
            PersonalData.BIRTH_DATE,
            row.getObject("patient_id", UUID.class),
            row.getBytes("birth_date_enc"),
            LocalDate.class),
        row.getBoolean("has_address"),
        payer == null
            ? null
            : new CoveredBy(
                payer,
                Payer.Kind.valueOf(row.getString("kind")),
                row.getInt("order_no"),
                Coverage.Relationship.valueOf(row.getString("relationship")),
                row.getObject("eligibility_days", Integer.class)),
        unit == null
            ? null
            : new ScrubFacts.Filing(PayerRule.FilingUnit.valueOf(unit), row.getInt("filing_value")),
        new Charges(
            row.getObject("service_date", LocalDate.class),
            row.getString("place_of_service"),
            List.of((String[]) row.getArray("diagnoses").getArray()),
            Arrays.stream(json.readValue(row.getString("lines"), Line[].class))
                .map(
                    line ->
                        new WantedLine(
                            line.code(),
                            line.modifiers(),
                            line.units(),
                            line.cents(),
                            line.pointers()))
                .toList()),
        new ChargeNote.Known(
            lists.services,
            lists.diagnoses,
            lists.limits,
            lists.pairs,
            masks == null ? List.of() : List.of((String[]) masks.getArray()),
            lists.granted),
        lists.duplicates);
  }

  @Override
  public List<UUID> latestFinal(int most) {
    return database
        .sql("select id from encounter where state = 'FINALIZED' order by id desc limit :most")
        .param("most", most)
        .query(UUID.class)
        .list();
  }

  @Override
  public UUID save(Outcome outcome) {
    ScrubFacts facts = outcome.facts();
    List<Row> rows =
        outcome.findings().entrySet().stream()
            .flatMap(
                rule ->
                    rule.getValue().stream()
                        .map(
                            one ->
                                new Row(
                                    rule.getKey(),
                                    one.code(),
                                    one.severity().name(),
                                    one.lineNo(),
                                    one.inputs(),
                                    one.message())))
            .toList();
    long errors =
        rows.stream().filter(row -> row.severity().equals(ScrubRule.Severity.ERROR.name())).count();
    database
        .sql("update scrub_run set is_latest = false where encounter_id = :encounter and is_latest")
        .param("encounter", facts.encounter())
        .update();
    record Written(UUID id, boolean isNew) {}
    Written run =
        database
            .sql(
                """
                insert into scrub_run
                  (tenant_id, practice_id, encounter_id, claim_id, service_date, rule_set_id, set_number,
                   subject_hash, content_hash, first_pass, errors, warnings, micros, at)
                select visit.tenant_id, visit.practice_id, visit.id,
                       (select id from claim where encounter_id = visit.id order by order_no limit 1),
                       visit.service_date, :set, :number, :subject, :content,
                       :errors = 0 and visit.state = 'FINALIZED'
                         and not exists (select from scrub_run earlier
                                          where earlier.encounter_id = visit.id
                                            and earlier.at >= visit.finalized_at),
                       :errors, :warnings, :micros, :now
                  from encounter visit where visit.id = :encounter
                on conflict (encounter_id, set_number, subject_hash) do update set is_latest = true
                returning id, xmax = 0 as is_new
                """)
            .param("set", outcome.rules().id())
            .param("number", outcome.rules().number())
            .param("subject", outcome.subjectHash())
            .param("content", outcome.contentHash())
            .param("errors", errors)
            .param("warnings", rows.size() - errors)
            .param("micros", outcome.micros())
            .param("now", Timestamp.from(outcome.at()))
            .param("encounter", facts.encounter())
            .query((row, number) -> new Written(row.getObject(1, UUID.class), row.getBoolean(2)))
            .single();
    if (run.isNew() && !rows.isEmpty()) {
      write(run.id(), rows);
    }
    return run.id();
  }

  private void write(UUID run, List<Row> rows) {
    database
        .sql(
            """
            insert into scrub_finding
              (tenant_id, practice_id, scrub_run_id, rule_id, code, severity, line_no, inputs,
               message, content_hash, state, override_reason, override_by, override_at)
            select run.tenant_id, run.practice_id, run.id, rule.id, found ->> 'code',
                   found ->> 'severity', (found ->> 'line')::smallint, found -> 'inputs',
                   found ->> 'message', run.content_hash,
                   case when kept.override_reason is null then 'OPEN' else 'OVERRIDDEN' end,
                   kept.override_reason, kept.override_by, kept.override_at
              from scrub_run run
              cross join lateral jsonb_array_elements(:rows::jsonb) found
              join scrub_rule rule on rule.id = (found ->> 'rule')::uuid
              left join lateral (
                select old.override_reason, old.override_by, old.override_at
                  from scrub_run earlier join scrub_finding old on old.scrub_run_id = earlier.id
                  join scrub_rule known on known.id = old.rule_id
                 where earlier.encounter_id = run.encounter_id and old.state = 'OVERRIDDEN'
                   and old.content_hash = run.content_hash and old.code = rule.code
                   and found ->> 'severity' = 'ERROR' and known.condition = rule.condition
                   and old.line_no is not distinct from (found ->> 'line')::smallint
                   and old.inputs - :passing::text[] = (found -> 'inputs') - :passing::text[]
                 order by old.override_at desc limit 1) kept on true
             where run.id = :run
            """)
        .param("rows", json.writeValueAsString(rows))
        .param(
            "passing",
            Arrays.stream(Field.values())
                .filter(Field::isPassing)
                .map(Field::text)
                .toArray(String[]::new))
        .param("run", run)
        .update();
  }

  @Override
  public Optional<Run> run(UUID id) {
    return database
        .sql(RUN + " where run.id = :id")
        .param("id", id)
        .query((row, number) -> run(row))
        .optional();
  }

  @Override
  public Optional<Run> latest(UUID encounter) {
    return database
        .sql(RUN + " where run.encounter_id = :encounter and run.is_latest")
        .param("encounter", encounter)
        .query((row, number) -> run(row))
        .optional();
  }

  private Run run(ResultSet row) throws SQLException {
    return new Run(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("encounter_id", UUID.class),
        row.getObject("patient_id", UUID.class),
        row.getObject("rule_set_id", UUID.class),
        row.getInt("set_number"),
        row.getBoolean("first_pass"),
        row.getBoolean("is_latest"),
        row.getTimestamp("at").toInstant(),
        List.of(json.readValue(row.getString("findings"), Kept[].class)));
  }

  @Override
  public Optional<Finding> finding(UUID id) {
    return database
        .sql(
            """
            select found.id, found.practice_id, run.encounter_id, found.code, found.severity,
                   found.state = 'OVERRIDDEN' as overridden, run.is_latest
              from scrub_finding found join scrub_run run on run.id = found.scrub_run_id
             where found.id = :id for no key update of run
            """)
        .param("id", id)
        .query(
            (row, number) ->
                new Finding(
                    row.getObject("id", UUID.class),
                    row.getObject("practice_id", UUID.class),
                    row.getObject("encounter_id", UUID.class),
                    row.getString("code"),
                    ScrubRule.Severity.valueOf(row.getString("severity")),
                    row.getBoolean("overridden"),
                    row.getBoolean("is_latest")))
        .optional();
  }

  @Override
  public boolean override(UUID finding, String reason, Instant now) {
    return database
            .sql(
                """
                update scrub_finding
                   set state = 'OVERRIDDEN', override_reason = :reason, override_by = :actor,
                       override_at = :now
                 where id = :id and state = 'OPEN'
                """)
            .param("reason", reason)
            .param("actor", TenantContext.require().actor())
            .param("now", Timestamp.from(now))
            .param("id", finding)
            .update()
        == 1;
  }

  @Override
  public List<Group> groups(UUID practice) {
    return database
        .sql(
            """
            select found.code, coalesce(min(rule.name), 'File') as name, found.severity, count(*) as count
              from scrub_run run
              join encounter visit on visit.id = run.encounter_id and visit.state <> 'VOIDED'
              join scrub_finding found on found.scrub_run_id = run.id and found.state = 'OPEN'
              left join scrub_rule rule on rule.id = found.rule_id
             where run.practice_id = :practice and run.is_latest and run.errors + run.warnings > 0
             group by found.code, found.severity
             order by found.severity, count(*) desc, found.code limit 200
            """)
        .param("practice", practice)
        .query(Group.class)
        .list();
  }

  @Override
  public List<Shown> page(UUID practice, String code, Place after, int most) {
    return database
        .sql(
            """
            select found.id as finding, visit.id, visit.service_date, visit.state,
                   patient.id as patient_id, patient.first_name_enc, patient.last_name_enc,
                   payer.name as payer, found.severity,
                   found.message,
                   coalesce(rule.fix_text, 'Correct it, then check again.') as fix_text,
                   coalesce(rule.target, found.inputs ->> 'target') as target
              from scrub_run run
              join encounter visit on visit.id = run.encounter_id and visit.state <> 'VOIDED'
              join scrub_finding found on found.scrub_run_id = run.id and found.state = 'OPEN'
              left join scrub_rule rule on rule.id = found.rule_id
              join patient on patient.id = visit.patient_id
              left join coverage on coverage.id = visit.coverage_id
              left join payer on payer.id = coverage.payer_id
             where run.practice_id = :practice and run.is_latest and run.errors + run.warnings > 0
               and (cast(:code as text) is null or found.code = :code)
               and (cast(:day as date) is null
                    or run.service_date >= cast(:day as date)
                      and (run.service_date, found.id) > (cast(:day as date), cast(:after as uuid)))
             order by run.service_date, found.id limit :most
            """)
        .param("practice", practice)
        .param("code", code)
        .param("day", after == null ? null : after.day())
        .param("after", after == null ? null : after.id())
        .param("most", most)
        .query((row, number) -> shown(row))
        .list();
  }

  private Shown shown(ResultSet row) throws SQLException {
    UUID patient = row.getObject("patient_id", UUID.class);
    return new Shown(
        row.getObject("finding", UUID.class),
        row.getObject("id", UUID.class),
        row.getObject("service_date", LocalDate.class),
        Encounter.State.valueOf(row.getString("state")),
        patient,
        new Patient.Name(
            personal.open(
                PersonalData.FIRST_NAME, patient, row.getBytes("first_name_enc"), String.class),
            personal.open(
                PersonalData.LAST_NAME, patient, row.getBytes("last_name_enc"), String.class)),
        row.getString("payer"),
        ScrubRule.Severity.valueOf(row.getString("severity")),
        row.getString("message"),
        row.getString("fix_text"),
        ScrubRule.Target.valueOf(row.getString("target")));
  }
}
