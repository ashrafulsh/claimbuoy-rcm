package io.claimbuoy.edi.adapter.out.jdbc;

import io.claimbuoy.edi.application.OutboundStore;
import io.claimbuoy.edi.application.SubmissionContents.Leaving;
import io.claimbuoy.edi.domain.OutboundBatch;
import io.claimbuoy.edi.domain.OutboundBatch.State;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcOutboundStore implements OutboundStore {

  private static final Duration BETWEEN_QUESTIONS = Duration.ofMinutes(5);
  private static final Duration WATCHED_AFTER_THE_END = Duration.ofDays(3).plusHours(1);
  private static final Duration BETWEEN_LATE_QUESTIONS = Duration.ofDays(1);
  private static final int MOST_AT_ONCE = 100;
  private static final String FREE = "(lease_until is null or lease_until < :now)";
  private static final String MINE = "id = :id and lease_token = :token";
  private static final String SHOWN =
      """
      outbound_batch.*, (select control_no from raw_file where id = outbound_batch.raw_file_id)
        as control_no
      """;

  private final JdbcClient database;

  JdbcOutboundStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public void begin(UUID batch, UUID practice, UUID payer, Instant now) {
    database
        .sql(
            """
            insert into outbound_batch (id, tenant_id, practice_id, payer_id, state_at)
            values (:id, :tenant, :practice, :payer, :now) on conflict do nothing
            """)
        .param("id", batch)
        .param("tenant", TenantContext.require().tenant())
        .param("practice", practice)
        .param("payer", payer)
        .param("now", Timestamp.from(now))
        .update();
  }

  @Override
  public Optional<OutboundBatch> take(Lease lease, Instant now) {
    return database
        .sql(
            """
            update outbound_batch
               set lease_token = :token, lease_until = :until, attempts = attempts + 1
             where id = :id and state in ('BUILDING', 'PREPARED', 'SENDING', 'UNKNOWN') and %s
            returning %s
            """
                .formatted(FREE, SHOWN))
        .param("token", lease.token())
        .param("until", Timestamp.from(lease.until()))
        .param("id", lease.batch())
        .param("now", Timestamp.from(now))
        .query(JdbcOutboundStore::batch)
        .optional();
  }

  @Override
  public boolean extend(Lease lease) {
    return mine("update outbound_batch set lease_until = :until where " + MINE, lease).update()
        == 1;
  }

  @Override
  public void release(Lease lease) {
    database
        .sql("update outbound_batch set lease_token = null, lease_until = null where " + MINE)
        .param("id", lease.batch())
        .param("token", lease.token())
        .update();
  }

  private JdbcClient.StatementSpec mine(String sql, Lease lease) {
    return database
        .sql(sql)
        .param("id", lease.batch())
        .param("token", lease.token())
        .param("until", Timestamp.from(lease.until()));
  }

  @Override
  public Set<UUID> fill(OutboundBatch batch, List<Leaving> claims, int from) {
    return new HashSet<>(
        database
            .sql(
                """
                insert into outbound_claim
                  (submission_id, tenant_id, practice_id, outbound_batch_id, claim_id, pcn, seq,
                   frequency, position)
                select submission, :tenant, :practice, :batch, claim, pcn, seq, frequency, position
                  from unnest(:submissions::uuid[], :claims::uuid[], :pcns::text[], :seqs::int[],
                              :frequencies::text[], :positions::int[])
                       as given (submission, claim, pcn, seq, frequency, position)
                 order by submission
                on conflict (submission_id) do update set position = excluded.position
                  where outbound_claim.outbound_batch_id = excluded.outbound_batch_id
                returning submission_id
                """)
            .param("tenant", TenantContext.require().tenant())
            .param("practice", batch.practice())
            .param("batch", batch.id())
            .param("submissions", claims.stream().map(Leaving::submission).toArray(UUID[]::new))
            .param("claims", claims.stream().map(Leaving::claim).toArray(UUID[]::new))
            .param(
                "pcns",
                claims.stream()
                    .map(one -> one.content().patientControlNumber())
                    .toArray(String[]::new))
            .param("seqs", claims.stream().map(Leaving::seq).toArray(Integer[]::new))
            .param("frequencies", claims.stream().map(Leaving::frequency).toArray(String[]::new))
            .param(
                "positions",
                IntStream.range(from, from + claims.size()).boxed().toArray(Integer[]::new))
            .query(UUID.class)
            .list());
  }

  @Override
  public void leaveOut(Collection<UUID> submissions) {
    database
        .sql("delete from outbound_claim where submission_id = any(:submissions)")
        .param("submissions", submissions.toArray(UUID[]::new))
        .update();
  }

  @Override
  public boolean prepared(Lease lease, UUID partner, UUID file, int claims, Instant now) {
    return mine(
                """
                update outbound_batch
                   set state = 'PREPARED', state_at = :now, partner_id = :partner,
                       raw_file_id = :file, claim_count = :claims, lease_until = :until
                 where %s and state = 'BUILDING'
                """
                    .formatted(MINE),
                lease)
            .param("partner", partner)
            .param("file", file)
            .param("claims", claims)
            .param("now", Timestamp.from(now))
            .update()
        == 1;
  }

  @Override
  public boolean putting(Lease lease, State expected, int notReceived, Instant now) {
    return mine(
                """
                update outbound_batch
                   set state = 'SENDING', state_at = :now, last_put_started_at = :now,
                       lease_until = :until, not_received_count = :notReceived,
                       next_question_at = null, code = null
                 where %s and state = :expected
                """
                    .formatted(MINE),
                lease)
            .param("expected", expected.name())
            .param("notReceived", notReceived)
            .param("now", Timestamp.from(now))
            .update()
        == 1;
  }

  @Override
  public boolean settle(
      Lease lease, State expected, State to, String code, String answer, Instant now) {
    return database
            .sql(
                """
                update outbound_batch
                   set state = :to, code = :code, lease_token = null, lease_until = null,
                       state_at = case when state = :to then state_at else :now end,
                       sent_at = case when :to = 'SENT' then cast(:now as timestamptz) end,
                       next_question_at =
                         case when :to = 'UNKNOWN' then cast(:next as timestamptz) end,
                       not_received_count =
                         case when :answer = 'RECEIVING' then 0 else not_received_count end,
                       last_answer = coalesce(:answer, last_answer),
                       last_answer_at = case when cast(:answer as text) is null
                         then last_answer_at else :now end
                 where %s and state = :expected
                """
                    .formatted(MINE))
            .param("id", lease.batch())
            .param("token", lease.token())
            .param("expected", expected.name())
            .param("to", to.name())
            .param("code", code)
            .param("answer", answer)
            .param("now", Timestamp.from(now))
            .param("next", Timestamp.from(now.plus(BETWEEN_QUESTIONS)))
            .update()
        == 1;
  }

  @Override
  public boolean sendAgain(UUID batch, Instant now) {
    return database
            .sql(
                """
                update outbound_batch
                   set state = case when raw_file_id is null then 'BUILDING' else 'PREPARED' end,
                       state_at = :now, code = null, not_received_count = 0, lease_token = null,
                       lease_until = null
                 where id = :id and state in ('HELD', 'REFUSED') and %s
                   and code is distinct from :reused
                """
                    .formatted(FREE))
            .param("id", batch)
            .param("now", Timestamp.from(now))
            .param("reused", OutboundBatch.NUMBER_REUSED)
            .update()
        == 1;
  }

  @Override
  public boolean giveUp(OutboundBatch seen, String answer, Instant now) {
    return database
            .sql(
                """
                update outbound_batch
                   set state = 'ABANDONED', state_at = :now, lease_token = null, lease_until = null,
                       last_answer = coalesce(:answer, last_answer),
                       last_answer_at = case when cast(:answer as text) is null
                         then last_answer_at else :now end,
                       next_question_at = case when last_put_started_at is not null
                         then cast(:next as timestamptz) end
                 where id = :id and state in ('HELD', 'REFUSED', 'UNKNOWN') and %s
                   and last_put_started_at is not distinct from cast(:put as timestamptz)
                """
                    .formatted(FREE))
            .param("id", seen.id())
            .param("answer", answer)
            .param("now", Timestamp.from(now))
            .param("next", Timestamp.from(now.plus(BETWEEN_LATE_QUESTIONS)))
            .param("put", seen.lastPutAt() == null ? null : Timestamp.from(seen.lastPutAt()))
            .update()
        == 1;
  }

  @Override
  public boolean arrivedLate(UUID batch, Instant now) {
    return database
            .sql(
                """
                update outbound_batch set arrived_late_at = :now, next_question_at = null
                 where id = :id and state = 'ABANDONED' and arrived_late_at is null
                """)
            .param("id", batch)
            .param("now", Timestamp.from(now))
            .update()
        == 1;
  }

  @Override
  public List<OutboundBatch> holdStuck(Instant before, Instant now) {
    return forgotten(
        "state = 'HELD', code = 'STUCK'", "state in ('BUILDING', 'PREPARED')", before, now);
  }

  @Override
  public List<OutboundBatch> doubtLost(Instant before, Instant now) {
    return forgotten(
        "state = 'UNKNOWN', next_question_at = :now", "state = 'SENDING'", before, now);
  }

  private List<OutboundBatch> forgotten(String change, String found, Instant before, Instant now) {
    return database
        .sql(
            """
            update outbound_batch
               set %s, state_at = :now, lease_token = null, lease_until = null
             where id in (
               select id from outbound_batch where %s and state_at < :before and %s
                order by state_at, id limit :most for update skip locked)
            returning %s
            """
                .formatted(change, found, FREE, SHOWN))
        .param("now", Timestamp.from(now))
        .param("before", Timestamp.from(before))
        .param("most", MOST_AT_ONCE)
        .query(JdbcOutboundStore::batch)
        .list();
  }

  @Override
  public List<OutboundBatch> dueQuestions(Instant now) {
    return database
        .sql(
            """
            update outbound_batch
               set next_question_at = case
                     when state = 'UNKNOWN' then cast(:soon as timestamptz)
                     when state_at > :watched then cast(:tomorrow as timestamptz) end
             where id in (
               select id from outbound_batch where next_question_at <= :now and %s
                order by next_question_at, id limit :most for update skip locked)
            returning %s
            """
                .formatted(FREE, SHOWN))
        .param("soon", Timestamp.from(now.plus(BETWEEN_QUESTIONS)))
        .param("tomorrow", Timestamp.from(now.plus(BETWEEN_LATE_QUESTIONS)))
        .param(
            "watched",
            Timestamp.from(now.minus(WATCHED_AFTER_THE_END).plus(BETWEEN_LATE_QUESTIONS)))
        .param("now", Timestamp.from(now))
        .param("most", MOST_AT_ONCE)
        .query(JdbcOutboundStore::batch)
        .list();
  }

  @Override
  public long unknown() {
    return database
        .sql("select count(*) from outbound_batch where state = 'UNKNOWN'")
        .query(Long.class)
        .single();
  }

  @Override
  public Optional<OutboundBatch> find(UUID batch) {
    return database
        .sql("select " + SHOWN + " from outbound_batch where id = :id")
        .param("id", batch)
        .query(JdbcOutboundStore::batch)
        .optional();
  }

  @Override
  public List<OutboundBatch> page(Filter filter, UUID last, int most) {
    return database
        .sql(
            "select "
                + SHOWN
                + """
                   from outbound_batch
                  where (cast(:last as uuid) is null or id < cast(:last as uuid))
                    and (cast(:practice as uuid) is null or practice_id = cast(:practice as uuid))
                    and (cast(:state as text) is null or state = :state)
                  order by id desc limit :most
                  """)
        .param("last", Objects.toString(last, null))
        .param("practice", Objects.toString(filter.practice(), null))
        .param("state", Objects.toString(filter.state(), null))
        .param("most", most)
        .query(JdbcOutboundStore::batch)
        .list();
  }

  private static Instant time(Timestamp stored) {
    return stored == null ? null : stored.toInstant();
  }

  private static OutboundBatch batch(ResultSet row, int number) throws SQLException {
    return new OutboundBatch(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("payer_id", UUID.class),
        row.getObject("partner_id", UUID.class),
        row.getObject("raw_file_id", UUID.class),
        row.getObject("control_no", Integer.class),
        State.valueOf(row.getString("state")),
        row.getTimestamp("state_at").toInstant(),
        row.getString("code"),
        row.getInt("claim_count"),
        time(row.getTimestamp("last_put_started_at")),
        row.getInt("not_received_count"),
        row.getString("last_answer"),
        time(row.getTimestamp("last_answer_at")),
        time(row.getTimestamp("sent_at")));
  }
}
