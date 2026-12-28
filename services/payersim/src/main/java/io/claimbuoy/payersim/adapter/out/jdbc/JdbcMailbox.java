package io.claimbuoy.payersim.adapter.out.jdbc;

import io.claimbuoy.payersim.application.Mailbox;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcMailbox implements Mailbox {

  private static final String TAKEN =
      "select id, name, control_no, sha256, created_at from sim_file where direction = 'IN' and ";
  private static final String DELIVER =
      """
      with due as (
        update sim_event set done_at = now() where done_at is null and %s
        returning id, partner, name, payload)
      insert into sim_file (partner, direction, name, sha256, body)
      select partner, 'OUT', name, encode(sha256(payload), 'hex'), payload from due order by id
      """;

  private static final String NEXT =
      """
      partner = ? and due_at < (
        select min(due_at) + interval '1 day' from sim_event where partner = ? and done_at is null)
      """;

  private final JdbcClient database;

  JdbcMailbox(JdbcClient database) {
    this.database = database;
  }

  @Override
  public void open(String partner) {
    database
        .sql("insert into sim_mailbox (partner) values (?) on conflict do nothing")
        .param(partner)
        .update();
  }

  @Override
  public int nextControlNumber() {
    return database.sql("select nextval('sim_control_no')::integer").query(Integer.class).single();
  }

  @Override
  public boolean rejectsEnvelopes(String partner) {
    return database
        .sql("select rejects_envelopes from sim_mailbox where partner = ?")
        .param(partner)
        .query(Boolean.class)
        .single();
  }

  @Override
  public void rejectEnvelopes(String partner, boolean rejects) {
    database
        .sql("update sim_mailbox set rejects_envelopes = ? where partner = ?")
        .params(rejects, partner)
        .update();
  }

  @Override
  public Optional<Taken> take(
      String partner, String name, String sender, int controlNumber, byte[] body) {
    return database
        .sql(
            """
            insert into sim_file (partner, direction, name, sender, control_no, sha256, body)
            values (:partner, 'IN', :name, :sender, :number,
                    encode(sha256(cast(:body as bytea)), 'hex'), :body)
            on conflict (partner, sender, control_no) where direction = 'IN' do nothing
            returning id, name, control_no, sha256, created_at
            """)
        .param("partner", partner)
        .param("name", name)
        .param("sender", sender)
        .param("number", controlNumber)
        .param("body", body)
        .query(JdbcMailbox::taken)
        .optional();
  }

  @Override
  public Optional<Taken> taken(String partner, String sender, int controlNumber) {
    return database
        .sql(TAKEN + "partner = ? and sender = ? and control_no = ?")
        .params(partner, sender, controlNumber)
        .query(JdbcMailbox::taken)
        .optional();
  }

  @Override
  public Optional<Taken> takenByNumber(String partner, int controlNumber) {
    return database
        .sql(TAKEN + "partner = ? and control_no = ? order by id desc limit 1")
        .params(partner, controlNumber)
        .query(JdbcMailbox::taken)
        .optional();
  }

  @Override
  public Optional<Taken> takenByName(String partner, String name) {
    return database
        .sql(TAKEN + "partner = ? and name = ? order by id desc limit 1")
        .params(partner, name)
        .query(JdbcMailbox::taken)
        .optional();
  }

  private static Taken taken(ResultSet row, int number) throws SQLException {
    return new Taken(
        row.getObject("id", UUID.class),
        row.getString("name"),
        row.getInt("control_no"),
        row.getString("sha256"),
        row.getTimestamp("created_at").toInstant());
  }

  @Override
  public UUID answerLater(String partner, Later answer) {
    return database
        .sql(
            """
            insert into sim_event (partner, kind, due_at, name, payload)
            values (?, ?, ?, ?, ?) returning id
            """)
        .params(partner, answer.kind(), Timestamp.from(answer.due()), answer.name(), answer.body())
        .query(UUID.class)
        .single();
  }

  @Override
  public void offer(String partner, String name, byte[] body) {
    database
        .sql(
            """
            insert into sim_file (partner, direction, name, sha256, body)
            values (:partner, 'OUT', :name, encode(sha256(cast(:body as bytea)), 'hex'), :body)
            """)
        .param("partner", partner)
        .param("name", name)
        .param("body", body)
        .update();
  }

  @Override
  public boolean offerLastAgain(String partner) {
    return database
            .sql(
                """
                insert into sim_file (partner, direction, name, sha256, body)
                select partner, direction, name, sha256, body from sim_file
                 where partner = ? and direction = 'OUT' order by id desc limit 1
                """)
            .param(partner)
            .update()
        == 1;
  }

  @Override
  public Optional<Sent> lastSent(String partner) {
    return database
        .sql(
            """
            select name, body from sim_file
             where partner = ? and direction = 'OUT' order by id desc limit 1
            """)
        .param(partner)
        .query((row, number) -> new Sent(row.getString("name"), row.getBytes("body")))
        .optional();
  }

  @Override
  public List<Offered> offered(String partner) {
    return database
        .sql(
            """
            select id, name, length(body) as size, sha256, created_at from sim_file
             where partner = ? and direction = 'OUT' and confirmed_at is null
             order by id limit 100
            """)
        .param(partner)
        .query(
            (row, number) ->
                new Offered(
                    row.getObject("id", UUID.class),
                    row.getString("name"),
                    row.getLong("size"),
                    row.getString("sha256"),
                    row.getTimestamp("created_at").toInstant()))
        .list();
  }

  @Override
  public Optional<byte[]> content(String partner, UUID id) {
    return database
        .sql("select body from sim_file where partner = ? and direction = 'OUT' and id = ?")
        .params(partner, id)
        .query((row, number) -> row.getBytes("body"))
        .optional();
  }

  @Override
  public boolean confirm(String partner, UUID id) {
    return database
            .sql(
                """
                update sim_file set confirmed_at = coalesce(confirmed_at, now())
                 where partner = ? and direction = 'OUT' and id = ?
                """)
            .params(partner, id)
            .update()
        == 1;
  }

  @Override
  public int deliverDue(Instant now) {
    return database.sql(DELIVER.formatted("due_at <= ?")).param(Timestamp.from(now)).update();
  }

  @Override
  public int deliverNow(String partner) {
    return database.sql(DELIVER.formatted(NEXT)).params(partner, partner).update();
  }

  @Override
  public Overview overview(String partner) {
    List<Moved> files =
        database
            .sql(
                """
                select direction, name, length(body) as size, created_at,
                       (select count(*) from sim_claim where file_id = sim_file.id) as claims,
                       confirmed_at is not null as confirmed
                  from sim_file where partner = ? order by id desc limit 20
                """)
            .param(partner)
            .query(
                (row, number) ->
                    new Moved(
                        row.getString("direction"),
                        row.getString("name"),
                        row.getLong("size"),
                        row.getLong("claims"),
                        row.getTimestamp("created_at").toInstant(),
                        row.getBoolean("confirmed")))
            .list();
    return database
        .sql(
            """
            select rejects_envelopes,
                   (select count(*) from sim_event
                     where sim_event.partner = sim_mailbox.partner and done_at is null)
                   + (select count(*) from sim_auth
                       where sim_auth.partner = sim_mailbox.partner and route = 'FHIR'
                         and pended_until > now()) as waiting
              from sim_mailbox where partner = ?
            """)
        .param(partner)
        .query(
            (row, number) ->
                new Overview(row.getBoolean("rejects_envelopes"), row.getLong("waiting"), files))
        .single();
  }
}
