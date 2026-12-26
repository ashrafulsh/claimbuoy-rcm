package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.RuleSetStore;
import io.claimbuoy.billing.domain.scrub.ScrubRule;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcRuleSetStore implements RuleSetStore {

  private record Kinds(List<String> payers, List<String> practices) {}

  private static final String HEAD =
      """
      select known.id, known.number, known.state, known.effective_from, known.note,
             known.published_at, known.version, person.display_name as published_by,
             (select count(*) from scrub_rule where rule_set_id = known.id) as rules
        from scrub_rule_set known left join app_user person on person.id = known.published_by
      """;

  private static final String INSERT_RULES =
      """
      insert into scrub_rule
        (tenant_id, rule_set_id, code, name, severity, scope, condition, message, fix_text, target)
      select :tenant, :set, rule ->> 'code', rule ->> 'name', rule ->> 'severity',
             jsonb_build_object('payers', rule -> 'payers', 'practices', rule -> 'practices'),
             rule -> 'condition', rule ->> 'message', rule ->> 'fix', rule ->> 'target'
        from jsonb_array_elements(:rules::jsonb) rule
      """;

  private final JdbcClient database;
  private final JsonMapper json;

  JdbcRuleSetStore(JdbcClient database, JsonMapper json) {
    this.database = database;
    this.json = json;
  }

  @Override
  public void lock() {
    database
        .sql("select pg_advisory_xact_lock(hashtextextended('rules ' || :tenant, 0))")
        .param("tenant", TenantContext.require().tenant().toString())
        .query((row, number) -> true)
        .single();
  }

  @Override
  public Optional<InUse> inUse(LocalDate day) {
    return database
        .sql(
            """
            select id, number from scrub_rule_set
             where state = 'PUBLISHED' and effective_from <= :day
             order by effective_from desc limit 1
            """)
        .param("day", day)
        .query(InUse.class)
        .optional();
  }

  @Override
  public void install(List<ScrubRule.Wanted> rules, LocalDate from, String note, Instant now) {
    UUID set = added(null);
    insert(set, rules);
    database
        .sql(
            """
            update scrub_rule_set
               set state = 'PUBLISHED', effective_from = :first, note = :note, published_at = :now
             where id = :id
            """)
        .param("first", from)
        .param("note", note)
        .param("now", Timestamp.from(now))
        .param("id", set)
        .update();
  }

  private UUID added(UUID actor) {
    return database
        .sql(
            """
            insert into scrub_rule_set (tenant_id, number, created_by)
            select :tenant, coalesce(max(number), 0) + 1, :actor from scrub_rule_set
            returning id
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("actor", actor)
        .query(UUID.class)
        .single();
  }

  private void insert(UUID set, List<ScrubRule.Wanted> rules) {
    database
        .sql(INSERT_RULES)
        .param("tenant", TenantContext.require().tenant())
        .param("set", set)
        .param("rules", json.writeValueAsString(rules))
        .update();
  }

  @Override
  public List<Head> page(Integer before, int most) {
    return database
        .sql(
            HEAD
                + """
                 where cast(:before as integer) is null or known.number < :before
                 order by known.number desc limit :most
                """)
        .param("before", before)
        .param("most", most)
        .query(JdbcRuleSetStore::head)
        .list();
  }

  @Override
  public Optional<Head> find(UUID id) {
    return database
        .sql(HEAD + " where known.id = :id")
        .param("id", id)
        .query(JdbcRuleSetStore::head)
        .optional();
  }

  private static Head head(ResultSet row, int number) throws SQLException {
    return new Head(
        row.getObject("id", UUID.class),
        row.getInt("number"),
        State.valueOf(row.getString("state")),
        row.getObject("effective_from", LocalDate.class),
        row.getString("note"),
        row.getInt("rules"),
        at(row, "published_at"),
        row.getString("published_by"),
        row.getInt("version"));
  }

  @Override
  public List<KeptRule> rules(UUID set) {
    return database
        .sql("select * from scrub_rule where rule_set_id = :set order by code limit 200")
        .param("set", set)
        .query(
            (row, number) -> {
              Kinds scope = json.readValue(row.getString("scope"), Kinds.class);
              return new KeptRule(
                  row.getObject("id", UUID.class),
                  new ScrubRule.Wanted(
                      row.getString("code"),
                      row.getString("name"),
                      ScrubRule.Severity.valueOf(row.getString("severity")),
                      scope.payers(),
                      scope.practices(),
                      json.readValue(row.getString("condition"), Object.class),
                      row.getString("message"),
                      row.getString("fix_text"),
                      ScrubRule.Target.valueOf(row.getString("target"))));
            })
        .list();
  }

  @Override
  public Optional<UUID> draft() {
    return database
        .sql("select id from scrub_rule_set where state = 'DRAFT' limit 1")
        .query(UUID.class)
        .optional();
  }

  @Override
  public UUID copy(UUID from) {
    UUID set = added(TenantContext.require().actor());
    database
        .sql(
            """
            insert into scrub_rule
              (tenant_id, rule_set_id, code, name, severity, scope, condition, message, fix_text,
               target)
            select tenant_id, :set, code, name, severity, scope, condition, message, fix_text, target
              from scrub_rule where rule_set_id = :from
            """)
        .param("set", set)
        .param("from", from)
        .update();
    return set;
  }

  @Override
  public boolean touch(UUID set, int version) {
    return database
            .sql(
                """
                update scrub_rule_set set version = version + 1
                 where id = :id and version = :version and state = 'DRAFT'
                """)
            .param("id", set)
            .param("version", version)
            .update()
        == 1;
  }

  @Override
  public void add(UUID set, ScrubRule.Wanted rule) {
    insert(set, List.of(rule));
  }

  @Override
  public void change(UUID set, UUID rule, ScrubRule.Wanted wanted) {
    database
        .sql(
            """
                update scrub_rule known
                   set code = rule ->> 'code', name = rule ->> 'name',
                       severity = rule ->> 'severity', condition = rule -> 'condition',
                       scope = jsonb_build_object(
                         'payers', rule -> 'payers', 'practices', rule -> 'practices'),
                       message = rule ->> 'message', fix_text = rule ->> 'fix',
                       target = rule ->> 'target'
                  from cast(:rule as jsonb) rule
                 where known.id = :id and known.rule_set_id = :set
                """)
        .param("rule", json.writeValueAsString(wanted))
        .param("id", rule)
        .param("set", set)
        .update();
  }

  @Override
  public void remove(UUID set, UUID rule) {
    database
        .sql("delete from scrub_rule where id = :id and rule_set_id = :set")
        .param("id", rule)
        .param("set", set)
        .update();
  }

  @Override
  public UUID beginTest(UUID set, int version, Instant now) {
    return database
        .sql(
            """
            insert into scrub_test_run
              (tenant_id, rule_set_id, set_version, requested_by, requested_at)
            values (:tenant, :set, :version, :actor, :now) returning id
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("set", set)
        .param("version", version)
        .param("actor", TenantContext.require().actor())
        .param("now", Timestamp.from(now))
        .query(UUID.class)
        .single();
  }

  @Override
  public Optional<TestRun> test(UUID id) {
    return database
        .sql("select * from scrub_test_run where id = :id")
        .param("id", id)
        .query(this::tried)
        .optional();
  }

  @Override
  public Optional<TestRun> newestTest(UUID set) {
    return database
        .sql("select * from scrub_test_run where rule_set_id = :set order by id desc limit 1")
        .param("set", set)
        .query(this::tried)
        .optional();
  }

  private TestRun tried(ResultSet row, int number) throws SQLException {
    return new TestRun(
        row.getObject("id", UUID.class),
        row.getObject("rule_set_id", UUID.class),
        row.getInt("set_version"),
        TestState.valueOf(row.getString("state")),
        row.getInt("encounters"),
        List.of(json.readValue(row.getString("results"), Tried[].class)),
        at(row, "requested_at"),
        at(row, "finished_at"));
  }

  @Override
  public void endTest(UUID id, TestState state, int encounters, List<Tried> results, Instant now) {
    database
        .sql(
            """
            update scrub_test_run
               set state = :state, encounters = :encounters, results = :results::jsonb,
                   finished_at = :now
             where id = :id and state = 'RUNNING'
            """)
        .param("state", state.name())
        .param("encounters", encounters)
        .param("results", json.writeValueAsString(results))
        .param("now", Timestamp.from(now))
        .param("id", id)
        .update();
  }

  @Override
  public List<Visit> visits(List<UUID> ids) {
    return database
        .sql(
            """
            select known.id, known.service_date as day, patient.number as patient_number
              from encounter known join patient on patient.id = known.patient_id
             where known.id = any(:ids)
            """)
        .param("ids", ids.toArray(UUID[]::new))
        .query(Visit.class)
        .list();
  }

  @Override
  public List<String> zones() {
    return database
        .sql("select distinct time_zone from practice where status = 'ACTIVE' limit 100")
        .query(String.class)
        .list();
  }

  @Override
  public void publish(UUID set, LocalDate from, String note, Instant now, LocalDate yesterday) {
    database
        .sql(
            """
            update scrub_rule_set old set state = 'RETIRED'
             where old.state = 'PUBLISHED'
               and (old.effective_from >= :first
                    or exists (select from scrub_rule_set next
                                where next.state = 'PUBLISHED'
                                  and next.effective_from > old.effective_from
                                  and next.effective_from <= :yesterday))
            """)
        .param("first", from)
        .param("yesterday", yesterday)
        .update();
    database
        .sql(
            """
            update scrub_rule_set
               set state = 'PUBLISHED', effective_from = :first, note = :note,
                   published_by = :actor, published_at = :now, version = version + 1
             where id = :id and state = 'DRAFT'
            """)
        .param("first", from)
        .param("note", note)
        .param("actor", TenantContext.require().actor())
        .param("now", Timestamp.from(now))
        .param("id", set)
        .update();
  }

  private static Instant at(ResultSet row, String column) throws SQLException {
    Timestamp at = row.getTimestamp(column);
    return at == null ? null : at.toInstant();
  }
}
