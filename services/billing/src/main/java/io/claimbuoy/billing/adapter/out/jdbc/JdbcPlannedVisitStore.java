package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.EligibilityChecks;
import io.claimbuoy.billing.application.PlannedVisitStore;
import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.PlannedVisit;
import io.claimbuoy.billing.domain.PlannedVisit.Loaded;
import io.claimbuoy.billing.domain.PlannedVisit.Row;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcPlannedVisitStore implements PlannedVisitStore {

  private static final Place FIRST = new Place(-1, "", new UUID(0, 0));

  private final JdbcClient database;
  private final PersonalData personal;
  private final JsonMapper json;

  JdbcPlannedVisitStore(JdbcClient database, PersonalData personal, JsonMapper json) {
    this.database = database;
    this.personal = personal;
    this.json = json;
  }

  @Override
  public UUID add(Coverage coverage, LocalDate day) {
    try {
      return database
          .sql(
              """
              insert into planned_visit
                (tenant_id, practice_id, patient_id, coverage_id, visit_date, source, created_by)
              values (:tenant, :practice, :patient, :coverage, :day, 'PERSON', :actor)
              returning id
              """)
          .param("tenant", TenantContext.require().tenant())
          .param("practice", coverage.practiceId())
          .param("patient", coverage.patientId())
          .param("coverage", coverage.id())
          .param("day", day)
          .param("actor", TenantContext.require().actor())
          .query(UUID.class)
          .single();
    } catch (DuplicateKeyException known) {
      String detail = "This patient has a planned visit on this day.";
      throw Problems.faults(
          "visit-known", detail, List.of(new Problems.Fault("#/visitDate", detail)));
    }
  }

  @Override
  public Optional<UUID> remove(UUID id) {
    return database
        .sql("delete from planned_visit where id = :id returning practice_id")
        .param("id", id)
        .query(UUID.class)
        .optional();
  }

  @Override
  public Loaded load(List<Row> rows) {
    List<BadRow> bad = new ArrayList<>();
    int planned =
        database
            .sql(
                """
                with given as (
                  select * from unnest(:lines::bigint[], :practices::text[], :patients::text[],
                                       :days::date[]) as row (line, practice, patient, day)),
                matched as (
                  select given.line, given.day, practice.id as practice_id,
                         patient.id as patient_id, coverage.id as coverage_id
                    from given
                    left join practice
                      on practice.code = given.practice and practice.status = 'ACTIVE'
                    left join patient
                      on patient.practice_id = practice.id and patient.number = given.patient
                     and patient.status = 'ACTIVE'
                    left join lateral (
                      select id from coverage
                       where patient_id = patient.id and status = 'ACTIVE' and effective @> given.day
                       order by order_no limit 1) coverage on true),
                added as (
                  insert into planned_visit
                    (tenant_id, practice_id, patient_id, coverage_id, visit_date, source, created_by)
                  select :tenant, practice_id, patient_id, coverage_id, day, 'FILE', :actor
                    from matched where coverage_id is not null
                  on conflict on constraint planned_visit_once do nothing
                  returning id)
                select 0 as line, (select count(*) from added) as planned, null as missing
                union all
                select line, 0, case when practice_id is null then 'No open practice has this code.'
                                     when patient_id is null then 'No patient has this number.'
                                     else 'No coverage is valid on this day.' end
                  from matched where coverage_id is null
                 order by line
                """)
            .param("tenant", TenantContext.require().tenant())
            .param("actor", TenantContext.require().actor())
            .param("lines", rows.stream().map(Row::line).toArray(Long[]::new))
            .param("practices", rows.stream().map(Row::practice).toArray(String[]::new))
            .param("patients", rows.stream().map(Row::patient).toArray(String[]::new))
            .param("days", rows.stream().map(row -> row.day().toString()).toArray(String[]::new))
            .query(
                (row, number) -> {
                  if (row.getString("missing") != null) {
                    bad.add(new BadRow(row.getLong("line"), row.getString("missing")));
                  }
                  return row.getInt("planned");
                })
            .list()
            .getFirst();
    return new Loaded(planned, List.copyOf(bad));
  }

  @Override
  public List<PlannedVisit> on(UUID practice, LocalDate day, Place after, int most) {
    Place from = after == null ? FIRST : after;
    return database
        .sql(
            """
            with visits as materialized (
              select visit.id as visit_id, visit.visit_date, patient.id as patient_id,
                     patient.number, patient.first_name_enc, patient.last_name_enc,
                     visit.coverage_id as visit_coverage_id, payer.name as payer_name,
                     known.*,
                     case when known.id is null then 1 when known.state = 'ACTIVE' then 3
                          when known.state in ('REQUESTED', 'PENDING') then 2 else 0 end as place
                from planned_visit visit
                join patient on patient.id = visit.patient_id
                join coverage on coverage.id = visit.coverage_id
                join payer on payer.id = coverage.payer_id
                left join lateral (
                  select * from eligibility_check
                   where coverage_id = coverage.id and coverage_version = coverage.version
                     and service_type = :type
                     and on_date between visit.visit_date - 5 and visit.visit_date
                   order by id desc limit 1) known on true
               where visit.practice_id = :practice and visit.visit_date = :day)
            select visit_id, visit_date, patient_id, number, first_name_enc, last_name_enc,
                   visit_coverage_id, payer_name, place,
            """
                + JdbcEligibilityStore.COLUMNS
                + """
                    from visits known
                   where (place, number, visit_id)
                         > (:place, cast(:number as text), cast(:after as uuid))
                   order by place, number, visit_id limit :most
                  """)
        .param("practice", practice)
        .param("day", day)
        .param("type", EligibilityChecks.GENERAL)
        .param("place", from.place())
        .param("number", from.number())
        .param("after", from.visit())
        .param("most", most)
        .query((row, number) -> visit(row))
        .list();
  }

  @Override
  public int removeBefore(LocalDate day) {
    return database
        .sql("delete from planned_visit where visit_date < :day")
        .param("day", day)
        .update();
  }

  private PlannedVisit visit(ResultSet row) throws SQLException {
    UUID patient = row.getObject("patient_id", UUID.class);
    return new PlannedVisit(
        row.getObject("visit_id", UUID.class),
        patient,
        row.getString("number"),
        new Patient.Name(
            personal.open(
                PersonalData.FIRST_NAME, patient, row.getBytes("first_name_enc"), String.class),
            personal.open(
                PersonalData.LAST_NAME, patient, row.getBytes("last_name_enc"), String.class)),
        row.getObject("visit_coverage_id", UUID.class),
        row.getString("payer_name"),
        row.getObject("visit_date", LocalDate.class),
        row.getInt("place"),
        row.getObject("id") == null ? null : JdbcEligibilityStore.check(row, json));
  }
}
