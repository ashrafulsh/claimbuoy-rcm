package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.EligibilityStore;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.EligibilityCheck;
import io.claimbuoy.billing.domain.EligibilityCheck.Findings;
import io.claimbuoy.billing.domain.EligibilityCheck.Source;
import io.claimbuoy.billing.domain.EligibilityCheck.State;
import io.claimbuoy.billing.domain.EligibilityCheck.Trouble;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcEligibilityStore implements EligibilityStore {

  static final String COLUMNS =
      """
      known.id, known.practice_id, known.coverage_id, known.coverage_version, known.service_type,
      known.on_date, known.state, known.trace_no, known.source, known.requested_at,
      known.answered_at, known.summary::text
      """;
  private static final String SELECT = "select " + COLUMNS + " from eligibility_check known where ";

  private final JdbcClient database;
  private final JsonMapper json;

  JdbcEligibilityStore(JdbcClient database, JsonMapper json) {
    this.database = database;
    this.json = json;
  }

  @Override
  public Optional<EligibilityCheck> open(
      Coverage coverage, String serviceType, LocalDate onDate, Instant now) {
    return database
        .sql(
            """
            insert into eligibility_check as known
              (tenant_id, practice_id, coverage_id, coverage_version, service_type, on_date, source,
               requested_by, requested_at)
            values (:tenant, :practice, :coverage, :version, :type, :day, 'PERSON', :actor, :now)
            on conflict (coverage_id, service_type, on_date)
              where state in ('REQUESTED', 'PENDING') do nothing
            returning
            """
                + COLUMNS)
        .param("tenant", TenantContext.require().tenant())
        .param("practice", coverage.practiceId())
        .param("coverage", coverage.id())
        .param("version", coverage.version())
        .param("type", serviceType)
        .param("day", onDate)
        .param("actor", TenantContext.require().actor())
        .param("now", Timestamp.from(now))
        .query((row, number) -> check(row, json))
        .optional();
  }

  @Override
  public Optional<EligibilityCheck> alreadyOpen(
      UUID coverage, String serviceType, LocalDate onDate) {
    return database
        .sql(
            SELECT
                + """
                  coverage_id = :coverage and service_type = :type and on_date = :day
                    and state in ('REQUESTED', 'PENDING')
                  """)
        .param("coverage", coverage)
        .param("type", serviceType)
        .param("day", onDate)
        .query((row, number) -> check(row, json))
        .optional();
  }

  @Override
  public Optional<EligibilityCheck> newest(UUID coverage, String serviceType, LocalDate onDate) {
    return database
        .sql(
            SELECT
                + """
                  coverage_id = :coverage and service_type = :type and on_date = :day
                  order by id desc limit 1
                  """)
        .param("coverage", coverage)
        .param("type", serviceType)
        .param("day", onDate)
        .query((row, number) -> check(row, json))
        .optional();
  }

  @Override
  public Optional<EligibilityCheck> find(UUID id) {
    return database
        .sql(SELECT + "id = :id")
        .param("id", id)
        .query((row, number) -> check(row, json))
        .optional();
  }

  @Override
  public List<EligibilityCheck> ofCoverage(UUID coverage, UUID before, int most) {
    return database
        .sql(
            SELECT
                + """
                  coverage_id = :coverage
                    and (cast(:before as uuid) is null or id < cast(:before as uuid))
                  order by id desc limit :most
                  """)
        .param("coverage", coverage)
        .param("before", Objects.toString(before, null))
        .param("most", most)
        .query((row, number) -> check(row, json))
        .list();
  }

  @Override
  public Optional<EligibilityCheck> queue(UUID id) {
    return database
        .sql(
            """
            update eligibility_check known set state = 'PENDING', queued_at = now()
             where id = :id and state = 'REQUESTED' returning
            """
                + COLUMNS)
        .param("id", id)
        .query((row, number) -> check(row, json))
        .optional();
  }

  @Override
  public List<EligibilityCheck> queueSilentOnes(
      Instant askedBefore, Instant queuedBefore, Instant now, int most) {
    return database
        .sql(
            """
            update eligibility_check known set state = 'PENDING', queued_at = :now
             where id in (
               select id from eligibility_check
                where state = 'REQUESTED' and requested_at < :asked
                   or state = 'PENDING' and queued_at < :queued
                order by id limit :most for update skip locked)
            returning
            """
                + COLUMNS)
        .param("asked", Timestamp.from(askedBefore))
        .param("queued", Timestamp.from(queuedBefore))
        .param("most", most)
        .param("now", Timestamp.from(now))
        .query((row, number) -> check(row, json))
        .list();
  }

  @Override
  public int giveUp(Instant askedBefore, Instant now) {
    return database
        .sql(
            """
            update eligibility_check
               set state = 'FAILED', answered_at = :now, summary = :summary::jsonb
             where state = 'PENDING' and requested_at < :before
            """)
        .param("now", Timestamp.from(now))
        .param("before", Timestamp.from(askedBefore))
        .param("summary", json.writeValueAsString(Findings.only(State.FAILED, Trouble.NO_ANSWER)))
        .update();
  }

  @Override
  public List<State> answer(Map<UUID, Findings> answers, Instant now) {
    return database
        .sql(
            """
            update eligibility_check known
               set state = said.summary ->> 'state',
                   copay_cents = (said.summary ->> 'copayCents')::bigint,
                   coinsurance = round((said.summary ->> 'coinsurance')::numeric, 4),
                   deductible_total_cents = (said.summary ->> 'deductibleTotalCents')::bigint,
                   deductible_left_cents = (said.summary ->> 'deductibleLeftCents')::bigint,
                   summary = said.summary, answered_at = :now
              from (select id::uuid, summary from jsonb_each(:answers::jsonb) each (id, summary)) said
             where known.id = said.id
               and (known.state in ('REQUESTED', 'PENDING')
                    or known.state = 'FAILED' and said.summary ->> 'state' <> 'FAILED')
            returning known.state
            """)
        .param("now", Timestamp.from(now))
        .param("answers", json.writeValueAsString(answers))
        .query((row, number) -> State.valueOf(row.getString(1)))
        .list();
  }

  @Override
  public List<EligibilityCheck> beginNight(
      List<Night> practices, String serviceType, int mostOfOnePayer, Instant now) {
    return database
        .sql(
            """
            with wanted as (
              select distinct on (coverage.id)
                     coverage.id, coverage.tenant_id, coverage.practice_id, coverage.version,
                     coverage.payer_id, visit.visit_date
                from unnest(:practices::uuid[], :days::date[]) night (practice_id, today)
                join planned_visit visit
                  on visit.practice_id = night.practice_id
                 and visit.visit_date between night.today and night.today + 2
                join coverage on coverage.id = visit.coverage_id and coverage.status = 'ACTIVE'
               where not exists (
                 select 1 from eligibility_check earlier
                  where earlier.coverage_id = coverage.id and earlier.service_type = :type
                    and earlier.on_date between visit.visit_date - 5 and visit.visit_date
                    and (earlier.state in ('REQUESTED', 'PENDING')
                         or earlier.source = 'BATCH' and earlier.requested_at > :tonight
                         or earlier.state <> 'FAILED' and earlier.answered_at > :young
                            and earlier.coverage_version = coverage.version))
               order by coverage.id, visit.visit_date),
            ranked as (
              select *, row_number() over (partition by payer_id order by visit_date, id) as turn
                from wanted)
            insert into eligibility_check as known
              (tenant_id, practice_id, coverage_id, coverage_version, service_type, on_date, state,
               source, requested_at, queued_at)
            select tenant_id, practice_id, id, version, :type, visit_date, 'PENDING', 'BATCH', :now, :now
              from ranked where turn <= :most
            on conflict (coverage_id, service_type, on_date)
              where state in ('REQUESTED', 'PENDING') do nothing
            returning
            """
                + COLUMNS)
        .param("practices", practices.stream().map(Night::practice).toArray(UUID[]::new))
        .param(
            "days",
            practices.stream().map(night -> night.today().toString()).toArray(String[]::new))
        .param("type", serviceType)
        .param("most", mostOfOnePayer)
        .param("now", Timestamp.from(now))
        .param("tonight", Timestamp.from(now.minusSeconds(20 * 3600L)))
        .param("young", Timestamp.from(now.minusSeconds(3 * 86_400L)))
        .query((row, number) -> check(row, json))
        .list();
  }

  static EligibilityCheck check(ResultSet row, JsonMapper json) throws SQLException {
    State state = State.valueOf(row.getString("state"));
    String summary = row.getString("summary");
    Timestamp answered = row.getTimestamp("answered_at");
    return new EligibilityCheck(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("coverage_id", UUID.class),
        row.getInt("coverage_version"),
        row.getString("service_type"),
        row.getObject("on_date", LocalDate.class),
        row.getString("trace_no"),
        Source.valueOf(row.getString("source")),
        row.getTimestamp("requested_at").toInstant(),
        answered == null ? null : answered.toInstant(),
        summary == null ? Findings.only(state) : json.readValue(summary, Findings.class));
  }
}
