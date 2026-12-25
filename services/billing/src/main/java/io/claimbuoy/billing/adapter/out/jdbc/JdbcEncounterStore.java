package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.EncounterStore;
import io.claimbuoy.billing.domain.AuthTaking;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.KeptLine;
import io.claimbuoy.billing.domain.Encounter.State;
import io.claimbuoy.billing.domain.Encounter.Voiding;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcEncounterStore implements EncounterStore {

  private record Row(
      UUID id,
      String code,
      List<String> modifiers,
      int units,
      long cents,
      List<Integer> pointers,
      Long listed,
      UUID authorization) {

    WantedLine wanted() {
      return new WantedLine(code, modifiers, units, cents, pointers);
    }

    KeptLine kept() {
      return new KeptLine(id, listed, authorization);
    }
  }

  private final JdbcClient database;
  private final PersonalData personal;
  private final JsonMapper json;

  JdbcEncounterStore(JdbcClient database, PersonalData personal, JsonMapper json) {
    this.database = database;
    this.personal = personal;
    this.json = json;
  }

  @Override
  public UUID add(UUID practice, UUID patient, UUID parent, Content content) {
    UUID added =
        database
            .sql(
                """
                insert into encounter
                  (tenant_id, practice_id, patient_id, provider_id, service_date, place_of_service,
                   parent_encounter_id, created_by)
                values (:tenant, :practice, :patient, :provider, :day, :place, :parent, :actor)
                returning id
                """)
            .param("tenant", TenantContext.require().tenant())
            .param("practice", practice)
            .param("patient", patient)
            .param("provider", content.provider())
            .param("day", content.charges().serviceDate())
            .param("place", content.charges().place())
            .param("parent", parent)
            .param("actor", TenantContext.require().actor())
            .query(UUID.class)
            .single();
    write(Map.of(added, content));
    return added;
  }

  @Override
  public List<Known> known(List<Named> names) {
    return database
        .sql(
            """
            select given.line, practice.id as practice, patient.id as patient,
                   provider.id as provider, list.id as prices
              from unnest(:lines::bigint[], :practices::text[], :patients::text[], :npis::text[],
                          :days::date[]) as given (line, practice, patient, npi, day)
              left join practice
                on practice.code = given.practice and practice.status = 'ACTIVE'
              left join patient
                on patient.practice_id = practice.id and patient.number = given.patient
               and patient.status = 'ACTIVE'
              left join provider
                on provider.practice_id = practice.id and provider.npi = given.npi::char(10)
               and length(given.npi) = 10 and provider.status = 'ACTIVE'
              left join lateral (
                select id from fee_schedule
                 where practice_id = practice.id and status in ('CHECKED', 'ACTIVE')
                   and effective @> given.day
                 order by lower(effective) desc, id desc limit 1) list on true
             order by given.line limit 5000
            """)
        .param("lines", names.stream().map(Named::line).toArray(Long[]::new))
        .param("practices", names.stream().map(Named::practice).toArray(String[]::new))
        .param("patients", names.stream().map(Named::patient).toArray(String[]::new))
        .param("npis", names.stream().map(Named::npi).toArray(String[]::new))
        .param("days", names.stream().map(name -> name.day().toString()).toArray(String[]::new))
        .query(
            (row, number) ->
                new Known(
                    row.getLong("line"),
                    row.getObject("practice", UUID.class),
                    row.getObject("patient", UUID.class),
                    row.getObject("provider", UUID.class),
                    row.getObject("prices", UUID.class)))
        .list();
  }

  @Override
  public Set<String> addOnce(List<Wanted> visits) {
    Map<String, Content> contents =
        visits.stream().collect(Collectors.toMap(Wanted::reference, Wanted::content));
    Map<UUID, Content> added = new HashMap<>();
    Set<String> references = new HashSet<>();
    database
        .sql(
            """
            insert into encounter
              (tenant_id, practice_id, patient_id, provider_id, service_date, place_of_service,
               external_ref, created_by)
            select :tenant, practice, patient, provider, day, place, reference, :actor
              from unnest(:practices::uuid[], :patients::uuid[], :providers::uuid[], :days::date[],
                          :places::text[], :references::text[])
                   as wanted (practice, patient, provider, day, place, reference)
             order by reference
            on conflict (practice_id, external_ref) do nothing
            returning id, external_ref
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("actor", TenantContext.require().actor())
        .param("practices", visits.stream().map(Wanted::practice).toArray(UUID[]::new))
        .param("patients", visits.stream().map(Wanted::patient).toArray(UUID[]::new))
        .param(
            "providers", visits.stream().map(one -> one.content().provider()).toArray(UUID[]::new))
        .param(
            "days",
            visits.stream()
                .map(one -> one.content().charges().serviceDate().toString())
                .toArray(String[]::new))
        .param(
            "places",
            visits.stream().map(one -> one.content().charges().place()).toArray(String[]::new))
        .param("references", visits.stream().map(Wanted::reference).toArray(String[]::new))
        .query(
            row -> {
              String reference = row.getString("external_ref");
              references.add(reference);
              added.put(row.getObject("id", UUID.class), contents.get(reference));
            });
    write(added);
    return references;
  }

  @Override
  public Optional<Encounter> find(UUID id) {
    return database
        .sql(
            """
            select known.*,
                   array(select code from encounter_diagnosis
                          where encounter_id = known.id order by position) as diagnoses,
                   (select coalesce(jsonb_agg(
                             jsonb_build_object(
                               'id', id, 'code', code, 'modifiers', modifiers, 'units', units,
                               'cents', charge_cents, 'pointers', pointers,
                               'listed', listed_cents, 'authorization', prior_auth_line_id)
                             order by line_no), '[]')
                      from charge_line where encounter_id = known.id)::text as lines
              from encounter known where known.id = :id
            """)
        .param("id", id)
        .query((row, number) -> encounter(row))
        .optional();
  }

  @Override
  public boolean save(UUID id, int version, Content content) {
    int saved =
        database
            .sql(
                """
                update encounter
                   set provider_id = :provider, service_date = :day, place_of_service = :place,
                       version = version + 1
                 where id = :id and version = :version and state = 'OPEN'
                """)
            .param("provider", content.provider())
            .param("day", content.charges().serviceDate())
            .param("place", content.charges().place())
            .param("id", id)
            .param("version", version)
            .update();
    if (saved == 0) {
      return false;
    }
    database
        .sql("delete from encounter_diagnosis where encounter_id = :id")
        .param("id", id)
        .update();
    database.sql("delete from charge_line where encounter_id = :id").param("id", id).update();
    write(Map.of(id, content));
    return true;
  }

  private void write(Map<UUID, Content> visits) {
    String diagnoses =
        json.writeValueAsString(
            visits.entrySet().stream()
                .collect(
                    Collectors.toMap(
                        Map.Entry::getKey, visit -> visit.getValue().charges().diagnoses())));
    database
        .sql(
            """
            insert into encounter_diagnosis (encounter_id, tenant_id, practice_id, position, code)
            select known.id, known.tenant_id, known.practice_id, wanted.place, wanted.code
              from jsonb_each(:visits::jsonb) visit (id, codes)
              join encounter known on known.id = visit.id::uuid
              cross join lateral jsonb_array_elements_text(visit.codes)
                with ordinality wanted (code, place)
            """)
        .param("visits", diagnoses)
        .update();
    String lines =
        json.writeValueAsString(
            visits.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, visit -> rows(visit.getValue()))));
    database
        .sql(
            """
            insert into charge_line
              (tenant_id, practice_id, encounter_id, line_no, code, modifiers, units, charge_cents,
               pointers, listed_cents)
            select known.tenant_id, known.practice_id, known.id, place, wanted ->> 'code',
                   array(select jsonb_array_elements_text(wanted -> 'modifiers')),
                   (wanted ->> 'units')::int, (wanted ->> 'cents')::bigint,
                   array(select jsonb_array_elements_text(wanted -> 'pointers')::smallint),
                   (wanted ->> 'listed')::bigint
              from jsonb_each(:visits::jsonb) visit (id, lines)
              join encounter known on known.id = visit.id::uuid
              cross join lateral jsonb_array_elements(visit.lines)
                with ordinality given (wanted, place)
            """)
        .param("visits", lines)
        .update();
  }

  private static List<Row> rows(Content content) {
    List<WantedLine> lines = content.charges().lines();
    return IntStream.range(0, lines.size())
        .mapToObj(
            at -> {
              WantedLine line = lines.get(at);
              return new Row(
                  null,
                  line.code(),
                  line.modifiers(),
                  line.units(),
                  line.chargeCents(),
                  line.pointers(),
                  content.listedCents().get(at),
                  null);
            })
        .toList();
  }

  @Override
  public boolean hold(UUID id, int version) {
    return database
        .sql(
            """
            select id from encounter
             where id = :id and version = :version and state = 'OPEN' for update
            """)
        .param("id", id)
        .param("version", version)
        .query(UUID.class)
        .optional()
        .isPresent();
  }

  @Override
  public boolean finish(
      UUID id, int version, UUID coverage, List<UUID> authorizationLines, Instant now) {
    if (authorizationLines.stream().anyMatch(Objects::nonNull)) {
      database
          .sql(
              """
              update charge_line line set prior_auth_line_id = wanted.taken
                from unnest(:taken::uuid[]) with ordinality wanted (taken, place)
               where line.encounter_id = :id and line.line_no = wanted.place
                 and wanted.taken is not null
              """)
          .param("taken", authorizationLines.toArray(UUID[]::new))
          .param("id", id)
          .update();
    }
    return database
            .sql(
                """
                update encounter
                   set state = 'FINALIZED', finalized_at = :now, coverage_id = :coverage,
                       self_pay = cast(:coverage as uuid) is null, version = version + 1
                 where id = :id and version = :version and state = 'OPEN'
                """)
            .param("now", Timestamp.from(now))
            .param("coverage", coverage)
            .param("id", id)
            .param("version", version)
            .update()
        == 1;
  }

  @Override
  public boolean askToVoid(UUID id, int version, String reason) {
    return database
            .sql(
                """
                update encounter
                   set void_reason = :reason, void_requested_by = :actor, version = version + 1
                 where id = :id and version = :version and state = 'FINALIZED'
                   and void_requested_by is null
                """)
            .param("reason", reason)
            .param("actor", TenantContext.require().actor())
            .param("id", id)
            .param("version", version)
            .update()
        == 1;
  }

  @Override
  public boolean makeVoid(UUID id, int version, String reason, UUID asker, UUID approver) {
    return database
            .sql(
                """
                update encounter
                   set state = 'VOIDED', voided_at = now(), void_reason = :reason,
                       void_requested_by = :asker, void_approved_by = :approver,
                       version = version + 1
                 where id = :id and version = :version and state = 'FINALIZED'
                """)
            .param("reason", reason)
            .param("asker", asker)
            .param("approver", approver)
            .param("id", id)
            .param("version", version)
            .update()
        == 1;
  }

  @Override
  public List<Shown> page(Filter filter, Place after, int most, Instant now) {
    String wanted =
        switch (filter.tab()) {
          case ALL -> "true";
          case OPEN -> "known.state = 'OPEN'";
          case FINAL_TODAY ->
              """
              known.state = 'FINALIZED'
                and known.finalized_at
                    >= date_trunc('day', cast(:now as timestamptz), practice.time_zone)
              """;
          case VOID_ASKED -> "known.state = 'FINALIZED' and known.void_requested_by is not null";
        };
    return database
        .sql(
            """
            with found as (
              select known.* from encounter known join practice on practice.id = known.practice_id
               where known.practice_id = :practice
                 and (cast(:patient as uuid) is null or known.patient_id = :patient)
                 and (cast(:day as date) is null
                      or (known.service_date, known.id) < (cast(:day as date), cast(:after as uuid)))
                 and cast(:now as timestamptz) is not null and %s
               order by known.service_date desc, known.id desc limit :most)
            select found.id, found.service_date, found.state,
                   found.state = 'FINALIZED' and found.void_requested_by is not null as void_asked,
                   patient.id as patient_id, patient.number, patient.first_name_enc, patient.last_name_enc,
                   provider.first_name as provider_first, provider.last_name as provider_last,
                   coalesce(line.count, 0) as lines, coalesce(line.cents, 0) as cents
              from found
              join patient on patient.id = found.patient_id
              join provider on provider.id = found.provider_id
              left join lateral (
                select count(*) as count, sum(charge_cents) as cents
                  from charge_line where encounter_id = found.id) line on true
             order by found.service_date desc, found.id desc
            """
                .formatted(wanted))
        .param("practice", filter.practice())
        .param("patient", filter.patient())
        .param("day", after == null ? null : after.day())
        .param("after", after == null ? null : after.id())
        .param("now", Timestamp.from(now))
        .param("most", most)
        .query((row, number) -> shown(row))
        .list();
  }

  @Override
  public List<String> often(UUID provider, LocalDate since, int most) {
    return database
        .sql(
            """
            select line.code from encounter known
              join charge_line line on line.encounter_id = known.id
             where known.provider_id = :provider and known.service_date >= :since
               and known.state = 'FINALIZED'
             group by line.code order by count(*) desc, line.code limit :most
            """)
        .param("provider", provider)
        .param("since", since)
        .param("most", most)
        .query(String.class)
        .list();
  }

  @Override
  public List<AuthTaking.Open> holdAuthorizations(UUID coverage, Set<String> codes, LocalDate day) {
    return database
            .sql(
                """
            with held as materialized (
              select id from prior_auth
               where coverage_id = :coverage
                 and state in ('APPROVED', 'PARTIAL', 'EXPIRED', 'USED_UP')
                 and exists (select 1 from prior_auth_line line
                              where line.prior_auth_id = prior_auth.id and line.code = any(:codes)
                                and line.valid @> :day)
               order by id for update)
            select id from held
            """)
            .param("coverage", coverage)
            .param("codes", codes.toArray(String[]::new))
            .param("day", day)
            .query(UUID.class)
            .list()
            .isEmpty()
        ? List.of()
        : open(coverage, codes, day);
  }

  private List<AuthTaking.Open> open(UUID coverage, Set<String> codes, LocalDate day) {
    return database
        .sql(
            """
            select line.id, line.code, line.approved_units - line.used_units as units_left,
                   lower(line.valid) as first_day, upper(line.valid) - 1 as last_day
              from prior_auth known join prior_auth_line line on line.prior_auth_id = known.id
             where known.coverage_id = :coverage and line.code = any(:codes) and line.valid @> :day
               and known.state in ('APPROVED', 'PARTIAL', 'EXPIRED', 'USED_UP')
               and line.approved_units > line.used_units
             order by upper(line.valid), line.id limit 1000
            """)
        .param("coverage", coverage)
        .param("codes", codes.toArray(String[]::new))
        .param("day", day)
        .query(
            (row, number) ->
                new AuthTaking.Open(
                    row.getObject("id", UUID.class),
                    row.getString("code"),
                    row.getInt("units_left"),
                    new Days(
                        row.getObject("first_day", LocalDate.class),
                        row.getObject("last_day", LocalDate.class))))
        .list();
  }

  @Override
  public void take(Map<UUID, Integer> units) {
    move(units, 1);
  }

  @Override
  public void giveBack(Map<UUID, Integer> units) {
    move(units, -1);
  }

  private void move(Map<UUID, Integer> units, int way) {
    if (units.isEmpty()) {
      return;
    }
    List<UUID> lines = List.copyOf(units.keySet());
    UUID[] requests =
        database
            .sql(
                """
                select id from prior_auth
                 where id in (select prior_auth_id from prior_auth_line where id = any(:lines))
                 order by id for update
                """)
            .param("lines", lines.toArray(UUID[]::new))
            .query(UUID.class)
            .list()
            .toArray(UUID[]::new);
    int moved =
        database
            .sql(
                """
                update prior_auth_line line set used_units = used_units + wanted.units
                  from unnest(:lines::uuid[], :units::int[]) wanted (id, units)
                 where line.id = wanted.id
                """)
            .param("lines", lines.toArray(UUID[]::new))
            .param(
                "units", lines.stream().map(line -> way * units.get(line)).toArray(Integer[]::new))
            .update();
    if (moved != lines.size()) {
      throw new IllegalStateException("an authorization is gone");
    }
    database
        .sql(
            """
            with now_left as (
              select prior_auth_id as id,
                     bool_or(coalesce(approved_units, 0) > used_units) as has_units
                from prior_auth_line where prior_auth_id = any(:requests) group by prior_auth_id)
            update prior_auth known
               set version = version + 1,
                   state = case when not has_units then 'USED_UP'
                                else (select said.state from prior_auth_answer said
                                       where said.prior_auth_id = known.id and said.counted
                                         and said.state in ('APPROVED', 'PARTIAL')
                                       order by said.id desc limit 1) end
              from now_left
             where known.id = now_left.id
               and (known.state in ('APPROVED', 'PARTIAL') and not has_units
                    or known.state = 'USED_UP' and has_units)
            """)
        .param("requests", requests)
        .update();
  }

  private Encounter encounter(ResultSet row) throws SQLException {
    List<Row> lines = Arrays.asList(json.readValue(row.getString("lines"), Row[].class));
    Timestamp finalized = row.getTimestamp("finalized_at");
    String reason = row.getString("void_reason");
    return new Encounter(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("patient_id", UUID.class),
        row.getObject("provider_id", UUID.class),
        new Charges(
            row.getObject("service_date", LocalDate.class),
            row.getString("place_of_service"),
            List.of((String[]) row.getArray("diagnoses").getArray()),
            lines.stream().map(Row::wanted).toList()),
        lines.stream().map(Row::kept).toList(),
        row.getObject("coverage_id", UUID.class),
        row.getBoolean("self_pay"),
        State.valueOf(row.getString("state")),
        row.getObject("parent_encounter_id", UUID.class),
        row.getString("external_ref"),
        finalized == null ? null : finalized.toInstant(),
        reason == null
            ? null
            : new Voiding(
                reason,
                row.getObject("void_requested_by", UUID.class),
                row.getObject("void_approved_by", UUID.class)),
        row.getInt("version"));
  }

  private Shown shown(ResultSet row) throws SQLException {
    UUID patient = row.getObject("patient_id", UUID.class);
    return new Shown(
        row.getObject("id", UUID.class),
        row.getObject("service_date", LocalDate.class),
        State.valueOf(row.getString("state")),
        row.getBoolean("void_asked"),
        patient,
        row.getString("number"),
        new Patient.Name(
            personal.open(
                PersonalData.FIRST_NAME, patient, row.getBytes("first_name_enc"), String.class),
            personal.open(
                PersonalData.LAST_NAME, patient, row.getBytes("last_name_enc"), String.class)),
        new Patient.Name(row.getString("provider_first"), row.getString("provider_last")),
        row.getInt("lines"),
        row.getLong("cents"));
  }
}
