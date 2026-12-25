package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.PriorAuthStore;
import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.PriorAuth;
import io.claimbuoy.billing.domain.PriorAuth.Answer;
import io.claimbuoy.billing.domain.PriorAuth.Asked;
import io.claimbuoy.billing.domain.PriorAuth.Line;
import io.claimbuoy.billing.domain.PriorAuth.Route;
import io.claimbuoy.billing.domain.PriorAuth.State;
import io.claimbuoy.billing.domain.PriorAuth.Trouble;
import io.claimbuoy.billing.domain.PriorAuth.Urgency;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcPriorAuthStore implements PriorAuthStore {

  private record Row(
      String code,
      int requested,
      LocalDate from,
      LocalDate until,
      Integer approved,
      int used,
      LocalDate first,
      LocalDate last) {

    Line line() {
      return new Line(
          new Asked(code, requested, new Days(from, until)),
          approved,
          used,
          first == null ? null : new Days(first, last));
    }
  }

  private static final String COLUMNS =
      """
      known.id, known.practice_id, known.patient_id, known.coverage_id, known.provider_id,
      known.urgency, known.route, known.state, known.trace_no, known.round, known.created_at,
      known.sent_at, known.due_at, known.auth_number, known.reason_code, known.trouble,
      known.has_texts, known.version,
      (select jsonb_agg(
                jsonb_build_object(
                  'code', code, 'requested', requested_units, 'from', lower(wanted),
                  'until', upper(wanted) - 1, 'approved', approved_units, 'used', used_units,
                  'first', lower(valid), 'last', upper(valid) - 1)
                order by line.id)
         from prior_auth_line line where line.prior_auth_id = known.id)::text as lines
      """;
  private static final String SHOWN =
      "select "
          + COLUMNS
          + """
            , patient.number, patient.first_name_enc, patient.last_name_enc,
              payer.name as payer_name, provider.first_name as provider_first,
              provider.last_name as provider_last, ending.day as ends, %s as key
              from prior_auth known
              join patient on patient.id = known.patient_id
              join coverage on coverage.id = known.coverage_id
              join payer on payer.id = coverage.payer_id
              join provider on provider.id = known.provider_id
              join practice on practice.id = known.practice_id
              left join lateral (
                select min(upper(valid) - 1) as day from prior_auth_line line
                 where line.prior_auth_id = known.id and approved_units > used_units
                   and known.state in ('APPROVED', 'PARTIAL')) ending on true
             where %s
            """;
  private static final String NEWEST = "-round(extract(epoch from known.created_at), 6)";
  private static final String[] ALLOWED =
      Arrays.stream(State.values())
          .flatMap(
              before ->
                  Stream.of(State.PENDED, State.APPROVED, State.PARTIAL, State.DENIED, State.FAILED)
                      .filter(before::canBecome)
                      .map(after -> before + " " + after))
          .toArray(String[]::new);

  private final JdbcClient database;
  private final PersonalData personal;
  private final JsonMapper json;

  JdbcPriorAuthStore(JdbcClient database, PersonalData personal, JsonMapper json) {
    this.database = database;
    this.personal = personal;
    this.json = json;
  }

  @Override
  public PriorAuth add(
      Coverage coverage, UUID provider, Urgency urgency, Route route, List<Asked> lines) {
    UUID added =
        database
            .sql(
                """
                with added as (
                  insert into prior_auth
                    (tenant_id, practice_id, patient_id, coverage_id, provider_id, urgency, route,
                     created_by)
                  values (:tenant, :practice, :patient, :coverage, :provider, :urgency, :route,
                          :actor)
                  returning id),
                asked as (
                  insert into prior_auth_line
                    (prior_auth_id, tenant_id, practice_id, code, requested_units, wanted)
                  select added.id, :tenant, :practice, line.code, line.units,
                         daterange(line.first, line.last, '[]')
                    from added,
                         unnest(:codes::text[], :units::int[], :firsts::date[], :lasts::date[])
                           with ordinality line (code, units, first, last, place)
                   order by line.place)
                select id from added
                """)
            .param("tenant", TenantContext.require().tenant())
            .param("practice", coverage.practiceId())
            .param("patient", coverage.patientId())
            .param("coverage", coverage.id())
            .param("provider", provider)
            .param("urgency", urgency.name())
            .param("route", route.name())
            .param("actor", TenantContext.require().actor())
            .param("codes", lines.stream().map(Asked::code).toArray(String[]::new))
            .param("units", lines.stream().map(Asked::units).toArray(Integer[]::new))
            .param(
                "firsts",
                lines.stream().map(line -> line.days().first().toString()).toArray(String[]::new))
            .param(
                "lasts",
                lines.stream().map(line -> line.days().last().toString()).toArray(String[]::new))
            .query(UUID.class)
            .single();
    return find(added).orElseThrow();
  }

  @Override
  public Optional<PriorAuth> find(UUID id) {
    return database
        .sql("select " + COLUMNS + " from prior_auth known where known.id = :id")
        .param("id", id)
        .query((row, number) -> auth(row))
        .optional();
  }

  @Override
  public List<PriorAuth> all(Set<UUID> ids) {
    return database
        .sql("select " + COLUMNS + " from prior_auth known where known.id = any(:ids)")
        .param("ids", ids.toArray(UUID[]::new))
        .query((row, number) -> auth(row))
        .list();
  }

  @Override
  public Optional<Shown> shown(UUID id) {
    return database
        .sql(SHOWN.formatted(NEWEST, "known.id = :id"))
        .param("id", id)
        .query((row, number) -> shown(row))
        .optional();
  }

  @Override
  public List<Shown> page(Filter filter, Place after, int most, Instant now) {
    String key =
        switch (filter.tab()) {
          case ALL -> NEWEST;
          case WAITING, LATE -> "coalesce(round(extract(epoch from known.due_at), 6), 99999999999)";
          case ENDING -> "(ending.day - date '2000-01-01')::numeric";
          case DENIED -> "-round(extract(epoch from known.decided_at), 6)";
        };
    String wanted =
        switch (filter.tab()) {
          case ALL -> "true";
          case WAITING -> "known.state in ('SENT', 'PENDED')";
          case LATE -> "known.state in ('SENT', 'PENDED') and known.due_at < :now";
          case ENDING ->
              """
              known.state in ('APPROVED', 'PARTIAL')
                and ending.day between (cast(:now as timestamptz) at time zone practice.time_zone)::date
                                   and (cast(:now as timestamptz) at time zone practice.time_zone)::date + 14
              """;
          case DENIED -> "known.state in ('DENIED', 'FAILED')";
        };
    return database
        .sql(
            "select * from ("
                + SHOWN.formatted(key, wanted)
                + """
                   and (cast(:practice as uuid) is null or known.practice_id = :practice)
                   and (cast(:patient as uuid) is null or known.patient_id = :patient)) found
                   where cast(:key as numeric) is null
                      or (key, id) > (cast(:key as numeric), cast(:after as uuid))
                   order by key, id limit :most
                  """)
        .param("now", Timestamp.from(now))
        .param("practice", filter.practice())
        .param("patient", filter.patient())
        .param("key", after == null ? null : after.key())
        .param("after", after == null ? null : after.id())
        .param("most", most)
        .query((row, number) -> shown(row))
        .list();
  }

  @Override
  public List<Said> answers(UUID id) {
    return database
        .sql(
            """
            select at, state, auth_number, reason_code, trouble, said_by is not null as by_person,
                   counted
              from prior_auth_answer where prior_auth_id = :id order by id desc limit 100
            """)
        .param("id", id)
        .query(
            (row, number) ->
                new Said(
                    row.getTimestamp("at").toInstant(),
                    State.valueOf(row.getString("state")),
                    row.getString("auth_number"),
                    row.getString("reason_code"),
                    trouble(row),
                    row.getBoolean("by_person"),
                    row.getBoolean("counted")))
        .list();
  }

  @Override
  public Optional<PriorAuth> send(UUID id, Route route, Instant now, Instant due) {
    return database
        .sql(
            """
            update prior_auth known
               set state = 'SENT', route = :route, sent_at = :now, asked_at = :now, due_at = :due,
                   version = version + 1
             where id = :id and state = 'DRAFT' returning
            """
                + COLUMNS)
        .param("id", id)
        .param("route", route.name())
        .param("now", Timestamp.from(now))
        .param("due", due == null ? null : Timestamp.from(due))
        .query((row, number) -> auth(row))
        .optional();
  }

  @Override
  public Optional<PriorAuth> askAgain(UUID id, Instant askedBefore, int mostRounds, Instant now) {
    return database
        .sql(
            """
            update prior_auth known set round = round + 1, asked_at = :now
             where id = :id and state in ('SENT', 'PENDED') and route <> 'MANUAL'
               and asked_at < :before and round < :rounds
            returning
            """
                + COLUMNS)
        .param("id", id)
        .param("now", Timestamp.from(now))
        .param("before", Timestamp.from(askedBefore))
        .param("rounds", mostRounds)
        .query((row, number) -> auth(row))
        .optional();
  }

  @Override
  public List<PriorAuth> askSilentOnesAgain(
      Instant askedBefore, int mostRounds, int most, Instant now) {
    return database
        .sql(
            """
            update prior_auth known set round = round + 1, asked_at = :now
             where id in (
               select id from prior_auth
                where state in ('SENT', 'PENDED') and route <> 'MANUAL' and asked_at < :before
                  and round < :rounds
                order by asked_at limit :most for update skip locked)
            returning
            """
                + COLUMNS)
        .param("now", Timestamp.from(now))
        .param("before", Timestamp.from(askedBefore))
        .param("rounds", mostRounds)
        .param("most", most)
        .query((row, number) -> auth(row))
        .list();
  }

  @Override
  public List<Entered> giveUp(Instant askedBefore, int mostRounds, int most, Instant now) {
    return database
        .sql(
            """
            with given_up as (
              update prior_auth
                 set state = 'FAILED', trouble = 'NO_ANSWER', decided_at = :now,
                     version = version + 1
               where id in (
                 select id from prior_auth
                  where state = 'SENT' and route <> 'MANUAL' and asked_at < :before
                    and round >= :rounds
                  order by asked_at limit :most for update skip locked)
              returning id, tenant_id, practice_id, route, state, trouble),
            told as (
              insert into prior_auth_answer
                (prior_auth_id, tenant_id, practice_id, at, state, trouble, counted)
              select id, tenant_id, practice_id, cast(:now as timestamptz), state, trouble, true from given_up)
            select route, state from given_up
            """)
        .param("now", Timestamp.from(now))
        .param("before", Timestamp.from(askedBefore))
        .param("rounds", mostRounds)
        .param("most", most)
        .query(JdbcPriorAuthStore::entered)
        .list();
  }

  @Override
  public List<Entered> expire(Instant now) {
    return database
        .sql(
            """
            with ended as (
              update prior_auth known set state = 'EXPIRED', version = known.version + 1
                from practice
               where practice.id = known.practice_id and known.state in ('APPROVED', 'PARTIAL')
                 and (select max(coalesce(upper(valid), 'infinity')) from prior_auth_line line
                       where line.prior_auth_id = known.id and valid is not null)
                     <= (cast(:now as timestamptz) at time zone practice.time_zone)::date
              returning known.id, known.tenant_id, known.practice_id, known.auth_number,
                        known.route, known.state),
            told as (
              insert into prior_auth_answer
                (prior_auth_id, tenant_id, practice_id, at, state, auth_number, counted)
              select id, tenant_id, practice_id, cast(:now as timestamptz), state, auth_number, true from ended)
            select route, state from ended
            """)
        .param("now", Timestamp.from(now))
        .query(JdbcPriorAuthStore::entered)
        .list();
  }

  @Override
  public List<Entered> answer(Map<UUID, Answer> answers, Instant now) {
    return database
        .sql(
            """
            with said as materialized (
              select id::uuid, answer, answer ->> 'state' as state
                from jsonb_each(:answers::jsonb) each (id, answer)),
            before as materialized (
              select known.id, known.state from prior_auth known
               where known.id in (select id from said) order by known.id for update),
            changed as (
              update prior_auth known
                 set state = said.state, auth_number = said.answer ->> 'number',
                     reason_code = said.answer ->> 'reasonCode',
                     trouble = said.answer ->> 'trouble',
                     has_texts = (said.answer ->> 'texts')::boolean,
                     decided_at = case when said.state = 'PENDED' then null else cast(:now as timestamptz) end,
                     version = known.version + 1
                from said join before using (id)
               where known.id = said.id and before.state || ' ' || said.state = any(:allowed)
              returning known.id, known.route, known.state),
            lines as (
              update prior_auth_line line
                 set approved_units = (given ->> 'units')::int,
                     valid = case when given -> 'valid' ->> 'first' is null then null
                                  else daterange((given -> 'valid' ->> 'first')::date,
                                                 (given -> 'valid' ->> 'last')::date, '[]') end
                from changed join said using (id), jsonb_array_elements(said.answer -> 'lines') given
               where line.prior_auth_id = changed.id and line.code = given ->> 'code'),
            told as (
              insert into prior_auth_answer
                (prior_auth_id, tenant_id, practice_id, at, state, auth_number, reason_code,
                 trouble, said_by, counted)
              select known.id, known.tenant_id, known.practice_id, cast(:now as timestamptz), said.state,
                     said.answer ->> 'number', said.answer ->> 'reasonCode',
                     said.answer ->> 'trouble', cast(:actor as uuid), changed.id is not null
                from said join before using (id) join prior_auth known using (id)
                left join changed using (id)
               where not (before.state = 'PENDED' and said.state = 'PENDED'))
            select route, state from changed
            """)
        .param("answers", json.writeValueAsString(answers))
        .param("allowed", ALLOWED)
        .param("now", Timestamp.from(now))
        .param("actor", TenantContext.require().actor())
        .query(JdbcPriorAuthStore::entered)
        .list();
  }

  @Override
  public boolean cancel(UUID id, int version, Instant now) {
    return database
            .sql(
                """
                with cancelled as (
                  update prior_auth set state = 'CANCELLED', version = version + 1
                   where id = :id and version = :version and state in ('APPROVED', 'PARTIAL')
                  returning id, tenant_id, practice_id, auth_number)
                insert into prior_auth_answer
                  (prior_auth_id, tenant_id, practice_id, at, state, auth_number, said_by, counted)
                select id, tenant_id, practice_id, cast(:now as timestamptz), 'CANCELLED', auth_number, cast(:actor as uuid), true
                  from cancelled
                """)
            .param("id", id)
            .param("version", version)
            .param("now", Timestamp.from(now))
            .param("actor", TenantContext.require().actor())
            .update()
        == 1;
  }

  @Override
  public long late(Instant now) {
    return database
        .sql("select count(*) from prior_auth where state in ('SENT', 'PENDED') and due_at < :now")
        .param("now", Timestamp.from(now))
        .query(Long.class)
        .single();
  }

  @Override
  public List<AuthNeed.Granted> granted(UUID coverage, String code) {
    return database
        .sql(
            """
            select known.id, line.approved_units, line.used_units, lower(line.valid) as first_day,
                   upper(line.valid) - 1 as last_day
              from prior_auth known join prior_auth_line line on line.prior_auth_id = known.id
             where known.coverage_id = :coverage and line.code = :code and line.valid is not null
               and known.state in ('APPROVED', 'PARTIAL', 'EXPIRED', 'USED_UP')
             order by known.id desc limit 200
            """)
        .param("coverage", coverage)
        .param("code", code)
        .query(
            (row, number) ->
                new AuthNeed.Granted(
                    row.getObject("id", UUID.class),
                    code,
                    row.getInt("approved_units"),
                    row.getInt("used_units"),
                    new Days(
                        row.getObject("first_day", LocalDate.class),
                        row.getObject("last_day", LocalDate.class))))
        .list();
  }

  @Override
  public boolean reserve(UUID id, String code, int units, LocalDate on) {
    hold(id);
    int taken =
        database
            .sql(
                """
                update prior_auth_line line set used_units = line.used_units + :units
                  from prior_auth known
                 where known.id = :id and line.prior_auth_id = known.id and line.code = :code
                   and known.state in ('APPROVED', 'PARTIAL', 'EXPIRED', 'USED_UP')
                   and line.valid @> :on
                   and line.used_units + :units <= coalesce(line.approved_units, 0)
                """)
            .param("id", id)
            .param("code", code)
            .param("units", units)
            .param("on", on)
            .update();
    if (taken == 0) {
      return false;
    }
    database
        .sql(
            """
            update prior_auth known set state = 'USED_UP', version = version + 1
             where id = :id and state in ('APPROVED', 'PARTIAL')
               and not exists (
                 select 1 from prior_auth_line line
                  where line.prior_auth_id = known.id and approved_units > used_units)
            """)
        .param("id", id)
        .update();
    return true;
  }

  @Override
  public boolean giveBack(UUID id, String code, int units) {
    hold(id);
    int given =
        database
            .sql(
                """
                update prior_auth_line set used_units = used_units - :units
                 where prior_auth_id = :id and code = :code and used_units >= :units
                """)
            .param("id", id)
            .param("code", code)
            .param("units", units)
            .update();
    if (given == 0) {
      return false;
    }
    database
        .sql(
            """
            update prior_auth known
               set version = version + 1,
                   state = case when exists (
                     select 1 from prior_auth_line line
                      where line.prior_auth_id = known.id
                        and coalesce(approved_units, 0) < requested_units)
                     then 'PARTIAL' else 'APPROVED' end
             where id = :id and state = 'USED_UP'
            """)
        .param("id", id)
        .update();
    return true;
  }

  private void hold(UUID id) {
    database
        .sql("select id from prior_auth where id = :id for update")
        .param("id", id)
        .query(UUID.class)
        .optional();
  }

  private static Entered entered(ResultSet row, int number) throws SQLException {
    return new Entered(
        Route.valueOf(row.getString("route")), State.valueOf(row.getString("state")));
  }

  private static Trouble trouble(ResultSet row) throws SQLException {
    String trouble = row.getString("trouble");
    return trouble == null ? null : Trouble.valueOf(trouble);
  }

  private static Instant at(ResultSet row, String column) throws SQLException {
    Timestamp at = row.getTimestamp(column);
    return at == null ? null : at.toInstant();
  }

  private Shown shown(ResultSet row) throws SQLException {
    PriorAuth auth = auth(row);
    return new Shown(
        auth,
        row.getString("number"),
        new Patient.Name(
            personal.open(
                PersonalData.FIRST_NAME,
                auth.patientId(),
                row.getBytes("first_name_enc"),
                String.class),
            personal.open(
                PersonalData.LAST_NAME,
                auth.patientId(),
                row.getBytes("last_name_enc"),
                String.class)),
        row.getString("payer_name"),
        new Patient.Name(row.getString("provider_first"), row.getString("provider_last")),
        row.getObject("ends", LocalDate.class),
        row.getObject("key", BigDecimal.class));
  }

  private PriorAuth auth(ResultSet row) throws SQLException {
    return new PriorAuth(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("patient_id", UUID.class),
        row.getObject("coverage_id", UUID.class),
        row.getObject("provider_id", UUID.class),
        Urgency.valueOf(row.getString("urgency")),
        Route.valueOf(row.getString("route")),
        State.valueOf(row.getString("state")),
        row.getString("trace_no"),
        row.getInt("round"),
        at(row, "created_at"),
        at(row, "sent_at"),
        at(row, "due_at"),
        row.getString("auth_number"),
        row.getString("reason_code"),
        trouble(row),
        row.getBoolean("has_texts"),
        Arrays.stream(json.readValue(row.getString("lines"), Row[].class)).map(Row::line).toList(),
        row.getInt("version"));
  }
}
