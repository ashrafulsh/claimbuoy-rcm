package io.claimbuoy.edi.adapter.out.jdbc;

import io.claimbuoy.edi.application.FileStore;
import io.claimbuoy.edi.domain.FileId;
import io.claimbuoy.edi.domain.OutboundBatch;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.RawFile.Direction;
import io.claimbuoy.edi.domain.RawFile.Reason;
import io.claimbuoy.edi.domain.RawFile.State;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.platform.crypto.FileCipher;
import io.claimbuoy.platform.messaging.Leases;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcFileStore implements FileStore {

  private static final int MOST_SHOWN = 500;
  private static final String SELECT =
      """
      select file.id, partner_id, partner.name as partner_name, direction, partner_file_name,
             encode(sha256, 'hex') as hash, size_bytes, state, reason, waived, issue_count,
             duplicate_of, control_no, received_at, confirmed_at, processed_at
        from raw_file file join partner on partner.id = partner_id
      """;

  private final JdbcClient database;
  private final FileCipher cipher;
  private final Leases leases;
  private final JsonMapper json;

  JdbcFileStore(JdbcClient database, FileCipher cipher, Leases leases, JsonMapper json) {
    this.database = database;
    this.cipher = cipher;
    this.leases = leases;
    this.json = json;
  }

  @Override
  public void begin(UUID file) {
    database
        .sql("insert into raw_arrival (raw_file_id, tenant_id) values (:file, :tenant)")
        .param("file", file)
        .param("tenant", tenant())
        .update();
  }

  @Override
  public void endArrival(UUID file) {
    int ended =
        database
            .sql("delete from raw_arrival where raw_file_id = :file")
            .param("file", file)
            .update();
    if (ended == 0) {
      throw new IllegalStateException("the parts of the file were given up already: " + file);
    }
  }

  @Override
  public void discardAbandoned(Instant before) {
    database
        .sql(
            """
            with gone as (
              delete from raw_arrival where started_at < :before returning raw_file_id)
            delete from raw_chunk where raw_file_id in (select raw_file_id from gone)
            """)
        .param("before", Timestamp.from(before))
        .update();
  }

  @Override
  public void chunk(UUID file, int number, byte[] clear) {
    database
        .sql(
            """
            insert into raw_chunk (raw_file_id, no, tenant_id, data)
            values (:file, :number, :tenant, :data)
            """)
        .param("file", file)
        .param("number", number)
        .param("tenant", tenant())
        .param("data", cipher.seal(file, number, clear))
        .update();
  }

  @Override
  public Optional<byte[]> chunk(UUID file, int number) {
    return database
        .sql("select data from raw_chunk where raw_file_id = :file and no = :number")
        .param("file", file)
        .param("number", number)
        .query((row, place) -> row.getBytes(1))
        .optional()
        .map(stored -> cipher.open(file, number, stored));
  }

  @Override
  public Optional<UUID> arrive(Arrived file) {
    return insert(file, State.RECEIVED, null);
  }

  @Override
  public void discard(UUID file) {
    database
        .sql(
            """
            with gone as (
              delete from raw_arrival where raw_file_id = :file returning raw_file_id)
            delete from raw_chunk where raw_file_id in (select raw_file_id from gone)
            """)
        .param("file", file)
        .update();
  }

  @Override
  public UUID repeat(Arrived file) {
    discard(file.id());
    return database
        .sql(
            """
            insert into raw_file
              (id, tenant_id, partner_id, direction, partner_file_id, partner_file_name, sha256,
               size_bytes, state, duplicate_of, processed_at)
            select :id, tenant_id, partner_id, direction, :offer, :name, sha256, size_bytes,
                   'DUPLICATE_FILE', id, now()
              from raw_file
             where partner_id = :partner and direction = 'IN' and sha256 = :hash
               and state <> 'DUPLICATE_FILE'
            returning id
            """)
        .param("id", file.id())
        .param("offer", file.partnerFileId())
        .param("name", file.name())
        .param("partner", file.partner())
        .param("hash", file.sha256())
        .query(UUID.class)
        .single();
  }

  @Override
  public void refuseTooLarge(Arrived file) {
    insert(file, State.QUARANTINED, Reason.TOO_LARGE);
  }

  private Optional<UUID> insert(Arrived file, State state, Reason reason) {
    return database
        .sql(
            """
            insert into raw_file
              (id, tenant_id, partner_id, direction, partner_file_id, partner_file_name, sha256,
               size_bytes, state, reason)
            values (:id, :tenant, :partner, 'IN', :offer, :name, :hash, :size, :state, :reason)
            on conflict do nothing returning id
            """)
        .param("id", file.id())
        .param("tenant", tenant())
        .param("partner", file.partner())
        .param("offer", file.partnerFileId())
        .param("name", file.name())
        .param("hash", file.sha256())
        .param("size", file.size())
        .param("state", state.name())
        .param("reason", reason == null ? null : reason.name())
        .query(UUID.class)
        .optional();
  }

  @Override
  public List<Known> known(UUID partner, List<String> offers) {
    return database
        .sql(
            """
            select id, partner_file_id, encode(sha256, 'hex') as hash, reason from raw_file
             where partner_id = :partner and partner_file_id = any (:offers)
            """)
        .param("partner", partner)
        .param("offers", offers.toArray(String[]::new))
        .query(
            (row, number) ->
                new Known(
                    row.getObject("id", UUID.class),
                    row.getString("partner_file_id"),
                    row.getString("hash"),
                    reason(row.getString("reason"))))
        .list();
  }

  @Override
  public void confirmed(UUID id, Instant at) {
    database
        .sql("update raw_file set confirmed_at = coalesce(confirmed_at, :at) where id = :id")
        .param("at", Timestamp.from(at))
        .param("id", id)
        .update();
  }

  @Override
  public Optional<RawFile> find(UUID id) {
    return database
        .sql(SELECT + " where file.id = :id")
        .param("id", id)
        .query(JdbcFileStore::file)
        .optional();
  }

  @Override
  public List<RawFile> before(Filter filter, UUID last, int most) {
    return database
        .sql(
            SELECT
                + """
                   where (cast(:last as uuid) is null or file.id < cast(:last as uuid))
                     and (cast(:direction as text) is null or direction = :direction)
                     and (cast(:state as text) is null or state = :state)
                     and (cast(:partner as uuid) is null or partner_id = cast(:partner as uuid))
                   order by file.id desc limit :most
                  """)
        .param("last", Objects.toString(last, null))
        .param("direction", Objects.toString(filter.direction(), null))
        .param("state", Objects.toString(filter.state(), null))
        .param("partner", Objects.toString(filter.partner(), null))
        .param("most", most)
        .query(JdbcFileStore::file)
        .list();
  }

  @Override
  public Contents contents(UUID id) {
    return new Contents(interchanges(id), sets(id), answers(id));
  }

  private List<ShownInterchange> interchanges(UUID file) {
    return database
        .sql(
            """
            select id, sender_id, receiver_id, control_no, interchange_date, accepted
              from interchange where raw_file_id = :file order by id limit :most
            """)
        .param("file", file)
        .param("most", MOST_SHOWN)
        .query(
            (row, number) ->
                new ShownInterchange(
                    row.getObject("id", UUID.class),
                    row.getString("sender_id"),
                    row.getString("receiver_id"),
                    row.getInt("control_no"),
                    row.getObject("interchange_date", LocalDate.class),
                    row.getBoolean("accepted")))
        .list();
  }

  private List<ShownSet> sets(UUID file) {
    return database
        .sql(
            """
            select interchange_id, group_control, set_control, type, state, issues::text
              from transaction_set
             where interchange_id in (select id from interchange where raw_file_id = :file)
             order by id limit :most
            """)
        .param("file", file)
        .param("most", MOST_SHOWN)
        .query(
            (row, number) ->
                new ShownSet(
                    row.getObject("interchange_id", UUID.class),
                    row.getInt("group_control"),
                    row.getString("set_control"),
                    row.getString("type"),
                    row.getString("state"),
                    texts(row.getString("issues"))))
        .list();
  }

  private List<ShownAnswer> answers(UUID file) {
    return database
        .sql(
            """
            select kind, about_control_no, about_set_control, pcn, issues::text,
                   coalesce(code, concat_ws(':', category, status)) as code,
                   about_interchange_id is not null or about_transaction_id is not null
                     or submission_id is not null as matched
              from ack_result where raw_file_id = :file order by id limit :most
            """)
        .param("file", file)
        .param("most", MOST_SHOWN)
        .query(
            (row, number) ->
                new ShownAnswer(
                    row.getString("kind"),
                    row.getObject("about_control_no", Integer.class),
                    row.getString("about_set_control"),
                    row.getString("pcn"),
                    row.getBoolean("matched"),
                    row.getString("code"),
                    texts(row.getString("issues"))))
        .list();
  }

  private List<String> texts(String array) {
    return List.of(json.readValue(array, String[].class));
  }

  @Override
  public boolean step(UUID id, State expected, State next, UUID token, Duration lease) {
    return leases.step("raw_file", id, expected.name(), next.name(), token, lease);
  }

  @Override
  public void stepBack(UUID id, UUID token) {
    database
        .sql(
            """
            update raw_file set lease_token = null, lease_until = now()
             where id = :id and lease_token = :token
            """)
        .param("id", id)
        .param("token", token)
        .update();
  }

  @Override
  public void end(UUID id, UUID token, State state, Reason reason, int issues) {
    int ended =
        database
            .sql(
                """
                update raw_file
                   set state = :state, reason = :reason, issue_count = :issues,
                       lease_token = null, lease_until = null, processed_at = now()
                 where id = :id and lease_token = :token
                """)
            .param("state", state.name())
            .param("reason", reason == null ? null : reason.name())
            .param("issues", issues)
            .param("id", id)
            .param("token", token)
            .update();
    if (ended == 0) {
      throw new IllegalStateException("another worker has the file " + id);
    }
  }

  @Override
  public boolean release(UUID id, Reason waived) {
    return database
            .sql(
                """
                update raw_file
                   set state = 'RECEIVED', reason = null, tries = 0, lease_until = null,
                       waived = array_append(array_remove(waived, :waived), :waived)
                 where id = :id and state = 'QUARANTINED' and reason = :waived and direction = 'IN'
                """)
            .param("waived", waived.name())
            .param("id", id)
            .update()
        == 1;
  }

  @Override
  public boolean keep(RawFile file, Reading reading) {
    List<Map<String, Object>> rows = new ArrayList<>();
    List<Map<String, Object>> sets = new ArrayList<>();
    for (Reading.Interchange one : reading.interchanges()) {
      UUID id = UUID.randomUUID();
      rows.add(
          Map.of(
              "id", id,
              "partner_id", file.partnerId(),
              "sender_id", one.senderId(),
              "receiver_id", one.receiverId(),
              "control_no", one.controlNumber(),
              "interchange_date", one.createdAt().toLocalDate().toString(),
              "accepted", one.accepted()));
      one.sets().forEach(set -> sets.add(row(id, set, set.accepted() ? "ACCEPTED" : "REJECTED")));
    }
    if (insertInterchanges(file.id(), Direction.IN, rows, file.waived()) < rows.size()) {
      return false;
    }
    insertSets(sets);
    insertAnswers(file.id(), reading.answers());
    return true;
  }

  private int insertInterchanges(
      UUID file, Direction direction, List<Map<String, Object>> rows, Set<Reason> waived) {
    return database
        .sql(
            """
            insert into interchange
              (id, tenant_id, partner_id, raw_file_id, direction, sender_id, receiver_id,
               control_no, interchange_date, accepted, number_waived)
            select id, :tenant, partner_id, coalesce(raw_file_id, :file), :direction, sender_id,
                   receiver_id, control_no, interchange_date, accepted, :waived
              from jsonb_populate_recordset(null::interchange, cast(:rows as jsonb))
            on conflict do nothing
            """)
        .param("tenant", tenant())
        .param("file", file)
        .param("direction", direction.name())
        .param("waived", waived.contains(Reason.CONTROL_NUMBER_REUSED))
        .param("rows", json.writeValueAsString(rows))
        .update();
  }

  private void insertSets(List<Map<String, Object>> rows) {
    if (rows.isEmpty()) {
      return;
    }
    database
        .sql(
            """
            insert into transaction_set
              (tenant_id, interchange_id, group_control, set_control, type, state, issues)
            select :tenant, interchange_id, group_control, set_control, type, state, issues
              from jsonb_populate_recordset(null::transaction_set, cast(:rows as jsonb))
            """)
        .param("tenant", tenant())
        .param("rows", json.writeValueAsString(rows))
        .update();
  }

  private static Map<String, Object> row(UUID interchange, Reading.Set set, String state) {
    return Map.of(
        "interchange_id", interchange,
        "group_control", set.groupControl(),
        "set_control", set.control(),
        "type", set.type(),
        "state", state,
        "issues", set.issues());
  }

  private void insertAnswers(UUID file, List<Reading.Answer> answers) {
    if (answers.isEmpty()) {
      return;
    }
    database
        .sql(
            """
            with given as (
              select kind, number, set, type, code, issues
                from jsonb_to_recordset(cast(:rows as jsonb))
                  as given (kind text, number integer, set text, type text, code text, issues jsonb))
            insert into ack_result
              (tenant_id, raw_file_id, kind, about_control_no, about_set_control,
               about_interchange_id, about_transaction_id, code, issues)
            select :tenant, :file, kind, number, set, envelope.id, sent.id, code, issues
              from given
              left join lateral (
                select out.id from interchange out
                 where given.kind = 'TA1' and out.direction = 'OUT' and out.control_no = given.number
                   and out.partner_id = (select partner_id from raw_file where id = :file)
                 order by out.id desc limit 1) envelope on true
              left join lateral (
                select one.id
                  from transaction_set one
                  join interchange out on out.id = one.interchange_id
                 where given.kind = '999' and one.state = 'WRITTEN'
                   and one.tenant_id = :tenant
                   and one.group_control = given.number
                   and (given.set is null or one.set_control = given.set and one.type = given.type)
                   and out.partner_id = (select partner_id from raw_file where id = :file)
                 order by one.id desc limit 1) sent on true
            """)
        .param("tenant", tenant())
        .param("file", file)
        .param(
            "rows",
            json.writeValueAsString(
                answers.stream()
                    .map(
                        answer ->
                            new AnswerRow(
                                answer.kind(),
                                answer.controlNumber(),
                                answer.set(),
                                answer.type(),
                                answer.code(),
                                answer.issues()))
                    .toList()))
        .update();
  }

  private record AnswerRow(
      String kind, int number, String set, String type, String code, List<String> issues) {}

  @Override
  public List<UUID> prepare(List<Outgoing> files) {
    if (files.isEmpty()) {
      return List.of();
    }
    List<UUID> ids = files.stream().map(file -> FileId.at(file.writtenAt())).toList();
    database
        .sql(
            """
            with made as (
              insert into raw_file
                (id, tenant_id, partner_id, direction, partner_file_name, sha256, size_bytes, state,
                 control_no)
              select id, :tenant, partner, 'OUT', name, hash, size, 'PREPARED', number
                from unnest(:ids::uuid[], :partners::uuid[], :names::text[], :hashes::bytea[],
                            :sizes::bigint[], :numbers::int[])
                  as given (id, partner, name, hash, size, number))
            insert into raw_chunk (raw_file_id, no, tenant_id, data)
            select id, 0, :tenant, data from unnest(:ids::uuid[], :contents::bytea[]) as given (id, data)
            """)
        .param("tenant", tenant())
        .param("ids", ids.toArray(UUID[]::new))
        .param("partners", files.stream().map(Outgoing::partner).toArray(UUID[]::new))
        .param("names", files.stream().map(Outgoing::name).toArray(String[]::new))
        .param("hashes", files.stream().map(Outgoing::sha256).toArray(byte[][]::new))
        .param(
            "sizes", files.stream().map(file -> (long) file.content().length).toArray(Long[]::new))
        .param("numbers", files.stream().map(Outgoing::controlNumber).toArray(Integer[]::new))
        .param("contents", sealed(ids, files))
        .update();
    List<Map<String, Object>> rows = new ArrayList<>();
    List<Map<String, Object>> sets = new ArrayList<>();
    for (int at = 0; at < files.size(); at++) {
      Outgoing file = files.get(at);
      if (file.controlNumber() == null) {
        continue;
      }
      UUID interchange = UUID.randomUUID();
      rows.add(
          Map.of(
              "id", interchange,
              "partner_id", file.partner(),
              "raw_file_id", ids.get(at),
              "sender_id", file.senderId(),
              "receiver_id", file.receiverId(),
              "control_no", file.controlNumber(),
              "interchange_date", file.writtenAt().atZone(ZoneOffset.UTC).toLocalDate().toString(),
              "accepted", true));
      file.sets().forEach(set -> sets.add(row(interchange, set, "WRITTEN")));
    }
    if (insertInterchanges(ids.getFirst(), Direction.OUT, rows, Set.of()) < rows.size()) {
      throw new IllegalStateException("a control number was used twice on one day");
    }
    insertSets(sets);
    return ids;
  }

  @Override
  public void answered(UUID question) {
    database
        .sql("update raw_file set state = 'SENT', processed_at = now() where id = :id")
        .param("id", question)
        .update();
  }

  @Override
  public void settle(UUID file, OutboundBatch.State batch) {
    State state =
        switch (batch) {
          case SENT -> State.SENT;
          case REFUSED, ABANDONED -> State.QUARANTINED;
          case PREPARED -> State.PREPARED;
          default -> State.UNKNOWN;
        };
    Reason reason =
        switch (batch) {
          case REFUSED -> Reason.REFUSED_BY_PARTNER;
          case ABANDONED -> Reason.WITHDRAWN;
          default -> null;
        };
    database
        .sql(
            """
            update raw_file set state = :state, reason = :reason, processed_at = now()
             where id = :id and direction = 'OUT'
            """)
        .param("id", file)
        .param("state", state.name())
        .param("reason", Objects.toString(reason, null))
        .update();
  }

  @Override
  public UUID keepAnswer(
      UUID id, UUID partner, String name, byte[] content, Reading reading, Reason trouble) {
    byte[] hash = sha256(content);
    State state =
        trouble != null
            ? State.QUARANTINED
            : reading.issues() > 0 ? State.PROCESSED_WITH_ISSUES : State.PROCESSED;
    Optional<UUID> taken =
        insert(new Arrived(id, partner, null, name, hash, content.length), state, trouble);
    if (taken.isEmpty()) {
      return database
          .sql(
              """
              select id from raw_file
               where partner_id = :partner and direction = 'IN' and sha256 = :hash
                 and state <> 'DUPLICATE_FILE'
              """)
          .param("partner", partner)
          .param("hash", hash)
          .query(UUID.class)
          .single();
    }
    chunk(id, 0, content);
    if (trouble == null) {
      keep(find(id).orElseThrow(), reading);
      database
          .sql("update raw_file set issue_count = :issues, processed_at = now() where id = :id")
          .param("issues", reading.issues())
          .param("id", id)
          .update();
    }
    return id;
  }

  private static byte[] sha256(byte[] content) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(content);
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  private byte[][] sealed(List<UUID> ids, List<Outgoing> files) {
    byte[][] contents = new byte[files.size()][];
    for (int at = 0; at < contents.length; at++) {
      contents[at] = cipher.seal(ids.get(at), 0, files.get(at).content());
    }
    return contents;
  }

  @Override
  public List<UUID> waiting(UUID partner) {
    return database
        .sql(
            """
            select id from raw_file
             where partner_id = :partner and direction = 'OUT' and state in ('PREPARED', 'UNKNOWN')
               and (lease_until is null or lease_until < now())
               and not exists (select from inquiry where request_file_id = raw_file.id)
               and not exists (select from outbound_batch where raw_file_id = raw_file.id)
             order by id limit 20
            """)
        .param("partner", partner)
        .query(UUID.class)
        .list();
  }

  @Override
  public List<Interrupted> interrupted(Instant before) {
    return database
        .sql(
            """
            update raw_file
               set state = case when tries < 2 then 'RECEIVED' else 'QUARANTINED' end,
                   reason = case when tries < 2 then null else 'PROCESSING_FAILED' end,
                   tries = tries + 1, lease_token = null, lease_until = null
             where id in (
               select id from raw_file
                where state = 'PROCESSING' and lease_until < :before order by id limit 100
                  for update skip locked)
            returning id, state
            """)
        .param("before", Timestamp.from(before))
        .query(
            (row, number) ->
                new Interrupted(
                    row.getObject("id", UUID.class),
                    row.getString("state").equals(State.QUARANTINED.name())))
        .list();
  }

  @Override
  public long quarantinedBetween(Instant from, Instant until) {
    return database
        .sql(
            """
            select count(*) from raw_file
             where state = 'QUARANTINED' and received_at >= :from and received_at < :until
            """)
        .param("from", Timestamp.from(from))
        .param("until", Timestamp.from(until))
        .query(Long.class)
        .single();
  }

  private static UUID tenant() {
    return TenantContext.require().tenant();
  }

  private static Reason reason(String stored) {
    return stored == null ? null : Reason.valueOf(stored);
  }

  private static Set<Reason> waived(String[] stored) {
    return Arrays.stream(stored).map(Reason::valueOf).collect(Collectors.toUnmodifiableSet());
  }

  private static Instant time(Timestamp stored) {
    return stored == null ? null : stored.toInstant();
  }

  private static RawFile file(ResultSet row, int number) throws SQLException {
    return new RawFile(
        row.getObject("id", UUID.class),
        row.getObject("partner_id", UUID.class),
        row.getString("partner_name"),
        Direction.valueOf(row.getString("direction")),
        row.getString("partner_file_name"),
        row.getString("hash"),
        row.getLong("size_bytes"),
        State.valueOf(row.getString("state")),
        reason(row.getString("reason")),
        waived((String[]) row.getArray("waived").getArray()),
        row.getInt("issue_count"),
        row.getObject("duplicate_of", UUID.class),
        row.getObject("control_no", Integer.class),
        row.getTimestamp("received_at").toInstant(),
        time(row.getTimestamp("confirmed_at")),
        time(row.getTimestamp("processed_at")));
  }
}
