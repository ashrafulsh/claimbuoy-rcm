package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.ClaimContent;
import io.claimbuoy.billing.application.ClaimStore;
import io.claimbuoy.billing.application.EncounterStore.Place;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.claim.ClaimState;
import io.claimbuoy.billing.domain.claim.Deadline;
import io.claimbuoy.billing.domain.claim.RejectStage;
import io.claimbuoy.billing.domain.claim.SubmissionState;
import io.claimbuoy.billing.domain.pricing.PriceStep;
import io.claimbuoy.billing.domain.pricing.PricedLine;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcClaimStore implements ClaimStore {

  private static final TypeReference<Map<SubmissionState, Integer>> COUNTS =
      new TypeReference<>() {};

  private static final String HEAD =
      """
      select claim.*, exists (select from deadline
                               where claim_id = claim.id and kind = 'FILING_ORIGINAL') as timed
        from claim
      """;

  private record Priced(
      UUID id,
      UUID line,
      long cents,
      Long expected,
      PricedLine.NoPrice reason,
      List<PriceStep> steps) {}

  private final JdbcClient database;
  private final JdbcClaimContents contents;
  private final PersonalData personal;
  private final JsonMapper json;

  JdbcClaimStore(
      JdbcClient database, JdbcClaimContents contents, PersonalData personal, JsonMapper json) {
    this.database = database;
    this.contents = contents;
    this.personal = personal;
    this.json = json;
  }

  @Override
  public Added add(NewClaim claim, Instant now) {
    Encounter visit = claim.visit();
    UUID added =
        database
            .sql(
                """
                insert into claim
                  (tenant_id, practice_id, encounter_id, coverage_id, payer_id, order_no,
                   service_date, state_at, charge_cents, expected_cents)
                values (:tenant, :practice, :visit, :coverage, :payer, 1, :day, :now, :cents,
                        :expected)
                returning id
                """)
            .param("tenant", TenantContext.require().tenant())
            .param("practice", visit.practiceId())
            .param("visit", visit.id())
            .param("coverage", claim.coverage())
            .param("payer", claim.payer())
            .param("day", visit.charges().serviceDate())
            .param("now", Timestamp.from(now))
            .param("cents", visit.charges().cents())
            .param("expected", claim.expectedCents())
            .query(UUID.class)
            .single();
    Deadline deadline = claim.deadline();
    List<Priced> lines = priced(claim);
    database
        .sql(
            """
                with owner as (
                  select id, tenant_id, practice_id from claim where id = :claim),
                noted as (
                  insert into claim_event
                    (tenant_id, practice_id, claim_id, kind, to_state, by, at)
                  select tenant_id, practice_id, id, 'BUILT', 'DRAFT', cast(:actor as uuid), :now
                    from owner),
                timed as (
                  insert into deadline (tenant_id, practice_id, kind, claim_id, due_on, basis)
                  select tenant_id, practice_id, :kind, id, :due, :basis::jsonb
                    from owner where cast(:kind as text) is not null)
                insert into claim_line
                  (id, tenant_id, practice_id, claim_id, charge_line_id, line_no, charge_cents,
                   expected_cents, no_price, price_steps)
                select (line ->> 'id')::uuid, tenant_id, practice_id, id, (line ->> 'line')::uuid, place,
                       (line ->> 'cents')::bigint, (line ->> 'expected')::bigint, line ->> 'reason',
                       line -> 'steps'
                  from owner cross join jsonb_array_elements(:lines::jsonb)
                    with ordinality wanted (line, place)
                """)
        .param("claim", added)
        .param("actor", TenantContext.require().actor())
        .param("now", Timestamp.from(now))
        .param("kind", deadline == null ? null : deadline.kind().name())
        .param("due", deadline == null ? null : deadline.due())
        .param("basis", deadline == null ? null : json.writeValueAsString(deadline.basis()))
        .param("lines", json.writeValueAsString(lines))
        .update();
    return new Added(added, lines.stream().map(Priced::id).toList());
  }

  private static List<Priced> priced(NewClaim claim) {
    return IntStream.range(0, claim.prices().size())
        .mapToObj(
            at -> {
              PricedLine price = claim.prices().get(at);
              return new Priced(
                  UUID.randomUUID(),
                  claim.visit().lines().get(at).id(),
                  claim.visit().charges().lines().get(at).chargeCents(),
                  price.expectedCents(),
                  price.reason(),
                  price.steps());
            })
        .toList();
  }

  @Override
  public Optional<Head> ofEncounter(UUID encounter) {
    return database
        .sql(HEAD + " where encounter_id = :encounter order by order_no limit 1")
        .param("encounter", encounter)
        .query((row, number) -> head(row))
        .optional();
  }

  @Override
  public Optional<Head> find(UUID claim) {
    return database
        .sql(HEAD + " where id = :id")
        .param("id", claim)
        .query((row, number) -> head(row))
        .optional();
  }

  private static Head head(ResultSet row) throws SQLException {
    return new Head(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("payer_id", UUID.class),
        row.getObject("service_date", LocalDate.class),
        ClaimState.valueOf(row.getString("state")),
        row.getString("pccn"),
        row.getBoolean("timed"),
        row.getInt("version"));
  }

  @Override
  public void checked(UUID claim, boolean isFirstPass) {
    database
        .sql("update claim set clean_first_pass = :first where id = :id")
        .param("first", isFirstPass)
        .param("id", claim)
        .update();
  }

  @Override
  public void add(UUID claim, Deadline deadline) {
    database
        .sql(
            """
            insert into deadline (tenant_id, practice_id, kind, claim_id, due_on, basis)
            select tenant_id, practice_id, :kind, id, :due, :basis::jsonb from claim where id = :claim
            on conflict (claim_id, kind) do nothing
            """)
        .param("claim", claim)
        .param("kind", deadline.kind().name())
        .param("due", deadline.due())
        .param("basis", json.writeValueAsString(deadline.basis()))
        .update();
  }

  @Override
  public List<UUID> holdSendable(Collection<UUID> claims) {
    return database
        .sql(
            """
            select claim.id from claim
              join encounter visit on visit.id = claim.encounter_id
             where claim.id = any(:claims) and visit.void_requested_by is null
             order by visit.id for no key update of visit
            """)
        .param("claims", claims.toArray(UUID[]::new))
        .query(UUID.class)
        .list();
  }

  @Override
  public List<Moved> move(Collection<Step> steps, Set<ClaimState> from, Instant now) {
    if (steps.isEmpty()) {
      return List.of();
    }
    steps.forEach(
        step ->
            from.forEach(
                state -> {
                  if (state != step.to() && !state.canBecome(step.to())) {
                    throw new IllegalArgumentException(state + " never becomes " + step.to());
                  }
                }));
    return database
        .sql(
            """
            with wanted as materialized (
              select (step ->> 'claim')::uuid as claim, step ->> 'to' as to_state,
                     step ->> 'kind' as kind, (step ->> 'submission')::uuid as submission,
                     coalesce(step -> 'detail', '{}') as detail, step ->> 'task' as task,
                     step ->> 'taskReason' as task_reason, step -> 'reject' as reject
                from jsonb_array_elements(:steps::jsonb) step),
            held as materialized (
              select claim.id, claim.state from claim
               where claim.id in (select claim from wanted) and claim.state = any(:from)
               order by claim.id for no key update),
            moved as (
              update claim
                 set state = wanted.to_state, state_at = :now, version = version + 1,
                     task = case when claim.task = 'TWO_LIVE_CLAIMS' then claim.task
                                 when wanted.to_state = 'QUEUED' then null
                                 else coalesce(wanted.task, claim.task) end,
                     task_reason = case when claim.task = 'TWO_LIVE_CLAIMS' then claim.task_reason
                                        when wanted.to_state = 'QUEUED' then null
                                        else coalesce(wanted.task_reason, claim.task_reason) end,
                     reject_stage = case when wanted.to_state = 'QUEUED' then null
                                         when wanted.reject ->> 'stage' is null then claim.reject_stage
                                         else wanted.reject ->> 'stage' end,
                     reject_codes = case when wanted.to_state = 'QUEUED' then null
                                         when wanted.reject ->> 'stage' is null then claim.reject_codes
                                         else wanted.reject -> 'codes' end,
                     reject_reason = case when wanted.to_state = 'QUEUED' then null
                                          when wanted.reject ->> 'stage' is null then claim.reject_reason
                                          else wanted.reject ->> 'reason' end
                from held join wanted on wanted.claim = held.id
               where claim.id = held.id and held.state <> wanted.to_state
              returning claim.id, claim.tenant_id, claim.practice_id, claim.encounter_id,
                        claim.payer_id, held.state as before, claim.state as after, wanted.kind,
                        wanted.submission, wanted.detail),
            noted as (
              insert into claim_event
                (tenant_id, practice_id, claim_id, submission_id, kind, from_state, to_state, by,
                 at, detail)
              select tenant_id, practice_id, id, submission, kind, before, after,
                     cast(:actor as uuid), :now, detail
                from moved)
            select id, practice_id, encounter_id, payer_id, before, after from moved order by id
            """)
        .param("steps", json.writeValueAsString(steps))
        .param("from", from.stream().map(Enum::name).toArray(String[]::new))
        .param("now", Timestamp.from(now))
        .param("actor", TenantContext.require().actor())
        .query(
            (row, number) ->
                new Moved(
                    row.getObject("id", UUID.class),
                    row.getObject("practice_id", UUID.class),
                    row.getObject("encounter_id", UUID.class),
                    row.getObject("payer_id", UUID.class),
                    ClaimState.valueOf(row.getString("before")),
                    ClaimState.valueOf(row.getString("after"))))
        .list();
  }

  @Override
  public void cancelDeadlines(UUID claim) {
    database
        .sql("update deadline set state = 'CANCELLED' where claim_id = :claim and state = 'OPEN'")
        .param("claim", claim)
        .update();
  }

  @Override
  public List<UUID> ready(UUID practice, UUID payer, int most) {
    return database
        .sql(
            """
            select id from claim
             where practice_id = :practice and state = 'READY'
               and (cast(:payer as uuid) is null or payer_id = :payer)
             order by service_date, id limit :most
            """)
        .param("practice", practice)
        .param("payer", payer)
        .param("most", most)
        .query(UUID.class)
        .list()
        .stream()
        .sorted()
        .toList();
  }

  @Override
  public Map<UUID, UUID> addBatches(UUID practice, Map<UUID, Integer> claimsOfPayers) {
    List<UUID> payers = claimsOfPayers.keySet().stream().sorted().toList();
    Map<UUID, UUID> added = new HashMap<>();
    database
        .sql(
            """
            insert into claim_batch (tenant_id, practice_id, payer_id, claims, created_by)
            select :tenant, :practice, payer, claims, :actor
              from unnest(:payers::uuid[], :claims::integer[]) as wanted (payer, claims)
            returning payer_id, id
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("practice", practice)
        .param("payers", payers.toArray(UUID[]::new))
        .param("claims", payers.stream().map(claimsOfPayers::get).toArray(Integer[]::new))
        .param("actor", TenantContext.require().actor())
        .query(
            row -> {
              added.put(row.getObject("payer_id", UUID.class), row.getObject("id", UUID.class));
            });
    return added;
  }

  @Override
  public Map<UUID, Prepared> prepare(Collection<UUID> claims) {
    return contents.of(claims);
  }

  @Override
  public Set<UUID> submit(List<NewSubmission> submissions) {
    return new HashSet<>(
        database
            .sql(
                """
                insert into claim_submission
                  (id, tenant_id, practice_id, claim_id, seq, pcn, frequency, payer_claim_number,
                   coverage_id, content_enc, content_hash, batch_id, from_state, created_by)
                select wanted.id, claim.tenant_id, claim.practice_id, claim.id,
                       coalesce((select max(seq) from claim_submission earlier
                                  where earlier.claim_id = claim.id), 0) + 1,
                       wanted.pcn, wanted.frequency, wanted.number, wanted.coverage,
                       wanted.content, wanted.hash, wanted.batch, wanted.before, :actor
                  from unnest(:ids::uuid[], :batches::uuid[], :claims::uuid[], :pcns::text[], :frequencies::text[],
                              :numbers::text[], :coverages::uuid[], :contents::bytea[],
                              :hashes::bytea[], :befores::text[])
                       as wanted (id, batch, claim, pcn, frequency, number, coverage, content, hash, before)
                  join claim on claim.id = wanted.claim
                 order by claim.id
                on conflict (tenant_id, pcn) do nothing
                returning claim_id
                """)
            .param("actor", TenantContext.require().actor())
            .param("batches", submissions.stream().map(NewSubmission::batch).toArray(UUID[]::new))
            .param("ids", submissions.stream().map(NewSubmission::id).toArray(UUID[]::new))
            .param("claims", submissions.stream().map(NewSubmission::claim).toArray(UUID[]::new))
            .param("pcns", submissions.stream().map(NewSubmission::pcn).toArray(String[]::new))
            .param(
                "frequencies",
                submissions.stream().map(NewSubmission::frequency).toArray(String[]::new))
            .param(
                "numbers",
                submissions.stream().map(NewSubmission::payerNumber).toArray(String[]::new))
            .param(
                "coverages",
                submissions.stream().map(one -> one.prepared().coverage()).toArray(UUID[]::new))
            .param(
                "contents",
                submissions.stream()
                    .map(
                        one ->
                            personal.seal(
                                PersonalData.CLAIM_CONTENT, one.id(), one.prepared().content()))
                    .toArray(byte[][]::new))
            .param(
                "hashes",
                submissions.stream().map(one -> hash(one.prepared())).toArray(byte[][]::new))
            .param(
                "befores",
                submissions.stream().map(one -> one.from().name()).toArray(String[]::new))
            .query(UUID.class)
            .list());
  }

  private byte[] hash(Prepared prepared) {
    try {
      return MessageDigest.getInstance("SHA-256")
          .digest(json.writeValueAsBytes(prepared.content()));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  @Override
  public void holdVisits(UUID batch) {
    database
        .sql(
            """
            select id from encounter
             where id in (select claim.encounter_id from claim_submission sent
                            join claim on claim.id = sent.claim_id where sent.batch_id = :batch)
             order by id for no key update
            """)
        .param("batch", batch)
        .query(UUID.class)
        .list();
  }

  @Override
  public boolean turnBatch(UUID batch, BatchState to, String code, Instant at) {
    return database
            .sql(
                """
                update claim_batch
                   set state = :to, state_code = :code, state_at = :at,
                       sent_at = case when :to = 'SENT' then cast(:at as timestamptz) end
                 where id = :id and state not in ('SENT', 'ABANDONED')
                """)
            .param("to", to.name())
            .param("code", code)
            .param("at", Timestamp.from(at))
            .param("id", batch)
            .update()
        == 1;
  }

  @Override
  public Optional<Instant> oldestQueued() {
    return database
        .sql(
            "select created_at from claim_batch where state = 'QUEUED' order by created_at limit 1")
        .query((row, at) -> row.getTimestamp("created_at").toInstant())
        .optional();
  }

  @Override
  public boolean hasQueued(UUID batch) {
    return database
        .sql(
            """
            select exists (select from claim_submission where batch_id = :batch and state = 'QUEUED')
            """)
        .param("batch", batch)
        .query(Boolean.class)
        .single();
  }

  @Override
  public List<Turned> turn(UUID batch, Collection<UUID> submissions, SubmissionState to) {
    return database
        .sql(
            """
            with turned as (
              update claim_submission set state = :to
               where batch_id = :batch and state = 'QUEUED'
                 and (cast(:ids as uuid[]) is null or id = any(:ids))
              returning id, claim_id, practice_id, batch_id, seq, pcn, frequency, from_state)
            select turned.*, payer.kind,
                   not exists (select from claim_submission later
                                where later.claim_id = turned.claim_id
                                  and later.seq > turned.seq) as newest,
                   exists (select from scrub_run run
                             join scrub_finding found on found.scrub_run_id = run.id
                            where run.encounter_id = claim.encounter_id and run.is_latest
                              and found.severity = 'ERROR' and found.state = 'OPEN') as broken
              from turned join claim on claim.id = turned.claim_id
              join payer on payer.id = claim.payer_id
             order by turned.claim_id
            """)
        .param("to", to.name())
        .param("batch", batch)
        .param("ids", submissions == null ? null : submissions.toArray(UUID[]::new))
        .query(
            (row, number) ->
                new Turned(sent(row), row.getBoolean("newest"), row.getBoolean("broken")))
        .list();
  }

  static Try sent(ResultSet row) throws SQLException {
    return new Try(
        row.getObject("id", UUID.class),
        row.getObject("claim_id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("batch_id", UUID.class),
        row.getInt("seq"),
        row.getString("pcn"),
        row.getString("frequency"),
        ClaimState.valueOf(row.getString("from_state")),
        Payer.Kind.valueOf(row.getString("kind")));
  }

  @Override
  public void omitted(List<Omission> omissions, Instant now) {
    UUID[] submissions = omissions.stream().map(Omission::submission).toArray(UUID[]::new);
    database
        .sql(
            """
            update scrub_run set is_latest = false
             where is_latest
               and encounter_id in (select claim.encounter_id from claim_submission sent
                                      join claim on claim.id = sent.claim_id
                                     where sent.id = any(:submissions))
            """)
        .param("submissions", submissions)
        .update();
    database
        .sql(
            """
            with wanted as materialized (
              select sent.claim_id, claim.encounter_id, gen_random_uuid() as run,
                     encode(sha256(convert_to('file ' || sent.id, 'UTF8')), 'hex') as subject,
                     (item ->> 'line')::smallint as line, item ->> 'message' as message,
                     item -> 'inputs' as inputs
                from jsonb_array_elements(:omissions::jsonb) item
                join claim_submission sent on sent.id = (item ->> 'submission')::uuid
                join claim on claim.id = sent.claim_id),
            added as (
              insert into scrub_run
                (id, tenant_id, practice_id, encounter_id, claim_id, service_date, rule_set_id,
                 set_number, subject_hash, content_hash, errors, warnings, micros, at)
              select wanted.run, last.tenant_id, last.practice_id, last.encounter_id,
                     wanted.claim_id, last.service_date, last.rule_set_id, last.set_number,
                     wanted.subject, last.content_hash, 1, 0, 0, :now
                from wanted
                join lateral (
                  select * from scrub_run where encounter_id = wanted.encounter_id
                   order by at desc, id desc limit 1) last on true)
            insert into scrub_finding
              (tenant_id, practice_id, scrub_run_id, code, severity, line_no, inputs, message,
               content_hash)
            select claim.tenant_id, claim.practice_id, wanted.run, 'EDI-001', 'ERROR', wanted.line,
                   wanted.inputs, wanted.message, wanted.subject
              from wanted join claim on claim.id = wanted.claim_id
            """)
        .param("omissions", json.writeValueAsString(omissions))
        .param("now", Timestamp.from(now))
        .update();
  }

  @Override
  public void arrivedLate(UUID batch, String reason, Instant now) {
    database
        .sql(
            """
            with doubted as (
              update claim set task = 'ARRIVED_LATE', task_reason = :reason, version = version + 1
                from claim_submission sent
               where sent.batch_id = :batch and sent.state = 'ABANDONED' and claim.id = sent.claim_id
                 and claim.state <> 'VOIDED'
                 and (claim.task is null or claim.task not in ('ARRIVED_LATE', 'TWO_LIVE_CLAIMS'))
              returning claim.id, claim.tenant_id, claim.practice_id, claim.state,
                        sent.id as submission)
            insert into claim_event
              (tenant_id, practice_id, claim_id, submission_id, kind, from_state, to_state, at,
               detail)
            select tenant_id, practice_id, id, submission, 'ARRIVED_LATE', state, state, :now,
                   jsonb_build_object('reason', cast(:reason as text))
              from doubted
            """)
        .param("batch", batch)
        .param("reason", reason)
        .param("now", Timestamp.from(now))
        .update();
  }

  @Override
  public boolean closeTask(UUID claim, int version, String note, Instant now) {
    return database
            .sql(
                """
                with closed as (
                  update claim set task = null, task_reason = null, version = version + 1
                   where id = :id and version = :version and task is not null
                  returning id, tenant_id, practice_id, state)
                insert into claim_event
                  (tenant_id, practice_id, claim_id, kind, from_state, to_state, by, at, detail)
                select tenant_id, practice_id, id, 'TASK_CLOSED', state, state,
                       cast(:actor as uuid), :now, jsonb_build_object('reason', cast(:note as text))
                  from closed
                """)
            .param("id", claim)
            .param("version", version)
            .param("note", note)
            .param("actor", TenantContext.require().actor())
            .param("now", Timestamp.from(now))
            .update()
        == 1;
  }

  @Override
  public Optional<Detail> detail(UUID claim) {
    return database
        .sql(
            """
            select claim.*, visit.patient_id, patient.number, patient.first_name_enc,
                   patient.last_name_enc, payer.name as payer, due.due_on, due.state as due_state,
                   (select jsonb_agg(
                             jsonb_build_object(
                               'id', line.id, 'chargeLine', line.charge_line_id, 'no', line.line_no,
                               'code', charge.code, 'modifiers', charge.modifiers,
                               'units', charge.units, 'chargeCents', line.charge_cents,
                               'expectedCents', line.expected_cents, 'noPrice', line.no_price,
                               'steps', line.price_steps)
                             order by line.line_no)
                      from claim_line line join charge_line charge on charge.id = line.charge_line_id
                     where line.claim_id = claim.id)::text as lines,
                   (select coalesce(jsonb_agg(
                             jsonb_build_object(
                               'id', id, 'batch', batch_id, 'seq', seq, 'pcn', pcn,
                               'frequency', frequency, 'state', state, 'at', created_at)
                             order by seq desc), '[]')
                      from claim_submission where claim_id = claim.id)::text as submissions,
                   (select coalesce(jsonb_agg(
                             jsonb_build_object(
                               'at', at, 'kind', kind, 'from', from_state, 'to', to_state,
                               'submission', submission_id, 'detail', detail)
                             order by id), '[]')
                      from (select * from claim_event where claim_id = claim.id
                             order by id desc limit 200) latest)::text as events,
                   (select coalesce(jsonb_agg(
                             jsonb_build_object(
                               'kind', kind, 'due', due_on, 'state', state, 'metOn', met_on,
                               'basis', basis)
                             order by due_on), '[]')
                      from deadline where claim_id = claim.id)::text as deadlines,
                   (select content_hash from claim_submission where claim_id = claim.id
                     order by seq desc limit 1) as sent_hash
              from claim
              join encounter visit on visit.id = claim.encounter_id
              join patient on patient.id = visit.patient_id
              join payer on payer.id = claim.payer_id
              left join deadline due
                on due.claim_id = claim.id and due.kind = 'FILING_ORIGINAL'
             where claim.id = :id
            """)
        .param("id", claim)
        .query(
            (row, number) -> {
              byte[] sent = row.getBytes("sent_hash");
              return new Detail(
                  shown(row),
                  row.getObject("practice_id", UUID.class),
                  row.getObject("coverage_id", UUID.class),
                  row.getObject("payer_id", UUID.class),
                  row.getString("pccn"),
                  row.getObject("clean_first_pass", Boolean.class),
                  row.getString("task_reason"),
                  row.getInt("version"),
                  List.of(json.readValue(row.getString("lines"), Line[].class)),
                  List.of(json.readValue(row.getString("submissions"), Submission[].class)),
                  List.of(json.readValue(row.getString("events"), Entry[].class)),
                  List.of(json.readValue(row.getString("deadlines"), Limit[].class)),
                  sent != null && isChanged(claim, sent));
            })
        .optional();
  }

  private boolean isChanged(UUID claim, byte[] sent) {
    return !MessageDigest.isEqual(sent, hash(contents.of(List.of(claim)).get(claim)));
  }

  @Override
  public List<Shown> page(Filter filter, Place after, int most, Instant now) {
    boolean isNear = filter.view() == View.FILING_NEAR;
    String wanted =
        switch (filter.view()) {
          case ALL -> "true";
          case TO_FIX -> "claim.state = 'SCRUB_FAILED'";
          case READY -> "claim.state = 'READY'";
          case ON_THE_WAY ->
              "claim.state in ('QUEUED', 'SUBMITTED', 'ACCEPTED_BY_CLEARINGHOUSE', 'ACCEPTED_BY_PAYER')";
          case REJECTED -> "claim.reject_stage is not null and claim.state <> 'VOIDED'";
          case NO_ANSWER ->
              "claim.state = 'SUBMITTED' and claim.state_at < cast(:now as timestamptz) - interval '7 days'";
          case NEEDS_PERSON -> "claim.task is not null";
          case FILING_NEAR ->
              """
              due.state = 'OPEN'
                 and due.due_on <= (cast(:now as timestamptz) at time zone practice.time_zone)::date + 30
              """;
        };
    return database
        .sql(
            """
            with found as (
              select claim.*, due.due_on, due.state as due_state, %1$s as place
                from claim
                join practice on practice.id = claim.practice_id
                %2$s join deadline due
                  on due.claim_id = claim.id and due.kind = 'FILING_ORIGINAL'
                 and due.practice_id = claim.practice_id
               where claim.practice_id = :practice and cast(:now as timestamptz) is not null
                 and (cast(:code as text) is null or claim.reject_codes ->> 0 = :code)
                 and (cast(:payer as uuid) is null or claim.payer_id = :payer)
                 and (cast(:day as date) is null
                      or (%1$s, claim.id) > (cast(:day as date), cast(:after as uuid)))
                 and %3$s
               order by %1$s, claim.id limit :most)
            select found.*, visit.patient_id, patient.number, patient.first_name_enc,
                   patient.last_name_enc, payer.name as payer
              from found
              join encounter visit on visit.id = found.encounter_id
              join patient on patient.id = visit.patient_id
              join payer on payer.id = found.payer_id
             order by found.place, found.id
            """
                .formatted(
                    isNear ? "due.due_on" : "claim.service_date", isNear ? "" : "left", wanted))
        .param("practice", filter.practice())
        .param("payer", filter.payer())
        .param("code", filter.rejectCode())
        .param("now", Timestamp.from(now))
        .param("day", after == null ? null : after.day())
        .param("after", after == null ? null : after.id())
        .param("most", most)
        .query((row, number) -> shown(row))
        .list();
  }

  private Shown shown(ResultSet row) throws SQLException {
    UUID patient = row.getObject("patient_id", UUID.class);
    String due = row.getString("due_state");
    String task = row.getString("task");
    return new Shown(
        row.getObject("id", UUID.class),
        ClaimState.valueOf(row.getString("state")),
        row.getTimestamp("state_at").toInstant(),
        row.getObject("service_date", LocalDate.class),
        row.getObject("encounter_id", UUID.class),
        patient,
        row.getString("number"),
        personal.name(patient, row),
        row.getString("payer"),
        row.getLong("charge_cents"),
        row.getObject("expected_cents", Long.class),
        row.getObject("due_on", LocalDate.class),
        due == null ? null : Deadline.State.valueOf(due),
        task == null ? null : Task.valueOf(task),
        reject(row));
  }

  private Reject reject(ResultSet row) throws SQLException {
    String stage = row.getString("reject_stage");
    return stage == null
        ? null
        : new Reject(
            RejectStage.valueOf(stage),
            List.of(json.readValue(row.getString("reject_codes"), String[].class)),
            row.getString("reject_reason"));
  }

  @Override
  public List<RejectGroup> rejectGroups(UUID practice, UUID payer, int most) {
    return database
        .sql(
            """
            select reject_stage, reject_codes ->> 0 as code, min(reject_reason) as reason,
                   count(*) as claims, sum(charge_cents) as cents
              from claim
             where practice_id = :practice and reject_stage is not null and state <> 'VOIDED'
               and (cast(:payer as uuid) is null or payer_id = :payer)
             group by reject_stage, reject_codes ->> 0
             order by count(*) desc, code limit :most
            """)
        .param("practice", practice)
        .param("payer", payer)
        .param("most", most)
        .query(
            (row, number) ->
                new RejectGroup(
                    RejectStage.valueOf(row.getString("reject_stage")),
                    row.getString("code"),
                    row.getString("reason"),
                    row.getInt("claims"),
                    row.getLong("cents")))
        .list();
  }

  @Override
  public List<Batch> batches(Collection<UUID> ids) {
    return database
        .sql(
            """
            select batch.*, payer.name as payer_name,
                   (select coalesce(jsonb_object_agg(state, count), '{}')
                      from (select state, count(*) as count from claim_submission
                             where batch_id = batch.id group by state) counted)::text as counts
              from claim_batch batch join payer on payer.id = batch.payer_id
             where batch.id = any(:ids) order by payer.name, batch.id
            """)
        .param("ids", ids.toArray(UUID[]::new))
        .query(
            (row, number) -> {
              Timestamp sent = row.getTimestamp("sent_at");
              Timestamp readable = row.getTimestamp("syntax_accepted_at");
              return new Batch(
                  row.getObject("id", UUID.class),
                  row.getObject("practice_id", UUID.class),
                  row.getObject("payer_id", UUID.class),
                  row.getString("payer_name"),
                  BatchState.valueOf(row.getString("state")),
                  row.getString("state_code"),
                  row.getTimestamp("state_at").toInstant(),
                  row.getInt("claims"),
                  sent == null ? null : sent.toInstant(),
                  readable == null ? null : readable.toInstant(),
                  row.getTimestamp("created_at").toInstant(),
                  json.readValue(row.getString("counts"), COUNTS));
            })
        .list();
  }

  @Override
  public Optional<Dispatch> dispatch(UUID batch) {
    return database
        .sql(
            """
            select batch.practice_id, sender.name
              from claim_batch batch join tenant_registry sender on sender.id = batch.tenant_id
             where batch.id = :batch
            """)
        .param("batch", batch)
        .query(
            (row, number) ->
                new Dispatch(row.getObject("practice_id", UUID.class), row.getString("name")))
        .optional();
  }

  @Override
  public List<Leaving> leaving(UUID batch, UUID after, int most) {
    return database
        .sql(
            """
            select id, claim_id, seq, pcn, frequency, payer_claim_number, content_enc
              from claim_submission
             where batch_id = :batch and state = 'QUEUED'
               and (cast(:after as uuid) is null or id > cast(:after as uuid))
             order by id limit :most
            """)
        .param("batch", batch)
        .param("after", Objects.toString(after, null))
        .param("most", most)
        .query(
            (row, number) -> {
              UUID id = row.getObject("id", UUID.class);
              return new Leaving(
                  id,
                  row.getObject("claim_id", UUID.class),
                  row.getInt("seq"),
                  row.getString("pcn"),
                  row.getString("frequency"),
                  row.getString("payer_claim_number"),
                  personal.open(
                      PersonalData.CLAIM_CONTENT,
                      id,
                      row.getBytes("content_enc"),
                      ClaimContent.class));
            })
        .list();
  }

  @Override
  public List<Due> deadlines(
      UUID practice, Deadline.State state, LocalDate before, Place after, int most) {
    return database
        .sql(
            """
            select due.id, due.kind, due.due_on, due.state, claim.id as claim_id,
                   claim.state as claim_state, claim.service_date, claim.charge_cents,
                   payer.name as payer
              from deadline due
              join claim on claim.id = due.claim_id
              join payer on payer.id = claim.payer_id
             where due.practice_id = :practice
               and %s
               and (cast(:before as date) is null or due.due_on < :before)
               and (cast(:day as date) is null
                    or (due.due_on, due.id) > (cast(:day as date), cast(:after as uuid)))
             order by due.due_on, due.id limit :most
            """
                .formatted(
                    state == null
                        ? "due.state in ('OPEN', 'MISSED')"
                        : "due.state = '" + state.name() + "'"))
        .param("practice", practice)
        .param("before", before)
        .param("day", after == null ? null : after.day())
        .param("after", after == null ? null : after.id())
        .param("most", most)
        .query(
            (row, number) ->
                new Due(
                    row.getObject("id", UUID.class),
                    Deadline.Kind.valueOf(row.getString("kind")),
                    row.getObject("due_on", LocalDate.class),
                    Deadline.State.valueOf(row.getString("state")),
                    row.getObject("claim_id", UUID.class),
                    ClaimState.valueOf(row.getString("claim_state")),
                    row.getObject("service_date", LocalDate.class),
                    row.getString("payer"),
                    row.getLong("charge_cents")))
        .list();
  }

  @Override
  public int missDeadlines(Instant now) {
    return database
        .sql(
            """
            update deadline due set state = 'MISSED'
              from practice
             where practice.id = due.practice_id and due.state = 'OPEN'
               and due.due_on < (cast(:now as timestamptz) at time zone practice.time_zone)::date
            """)
        .param("now", Timestamp.from(now))
        .update();
  }

  @Override
  public boolean isCoverageOut(UUID coverage) {
    return database
        .sql(
            """
            select exists (select from claim_submission
                            where coverage_id = :coverage
                              and state in ('QUEUED', 'SUBMITTED', 'ACCEPTED', 'ACCEPTED_BY_PAYER'))
            """)
        .param("coverage", coverage)
        .query(Boolean.class)
        .single();
  }

  @Override
  public boolean isCoverageClaimed(UUID coverage) {
    return database
        .sql("select exists (select from claim where coverage_id = :coverage)")
        .param("coverage", coverage)
        .query(Boolean.class)
        .single();
  }
}
