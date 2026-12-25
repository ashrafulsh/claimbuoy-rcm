package io.claimbuoy.platform.messaging;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class Relay implements Runnable {

  interface Connections {
    Connection open() throws SQLException;
  }

  enum Outcome {
    IDLE,
    BUSY,
    STUCK
  }

  static final int BATCH = 500;
  static final int TRIES = 10;

  private static final Logger LOG = LoggerFactory.getLogger(Relay.class);
  private static final int ENOUGH_BYTES = 8 * 1024 * 1024;
  private static final Duration BETWEEN_POLLS = Duration.ofMillis(200);
  private static final Duration AFTER_A_FAILURE = Duration.ofSeconds(1);
  private static final Duration WITHOUT_A_STOPPED_DESTINATION = Duration.ofSeconds(5);
  private static final String LEAD =
      "select pg_try_advisory_lock(hashtext('outbox-relay'), hashtext(?))";
  private static final String WAITING =
      """
      with waiting as materialized (
        select seq, id, tenant_id, destination, msg_key, headers->>'traceparent' as traceparent,
               coalesce((headers->>'priority')::int, 0) as priority, payload::text as body
          from outbox o
         where channel = ? and sent_at is null and failed_reason is null
           and destination <> all(?)
           and xid < pg_snapshot_xmin(pg_current_snapshot())
           and (channel = 'RABBIT' or not exists (
             select from outbox f
              where f.destination = o.destination and f.msg_key = o.msg_key and f.seq < o.seq
                and f.sent_at is null and f.failed_reason is not null))
         order by seq
         limit ?),
      measured as (
        select *, sum(octet_length(body)) over (order by seq) as bytes from waiting)
      select seq, id, tenant_id, destination, msg_key, traceparent, priority, body, bytes >= ?
        from measured
       where bytes - octet_length(body) < ?
       order by seq
      """;
  private static final String MARK =
      """
      update outbox o
         set attempts = o.attempts + 1,
             sent_at = case when a.reason is null then clock_timestamp() end,
             failed_reason = case when o.attempts + 1 >= ? then a.reason end
        from unnest(?, ?) as a(seq, reason)
       where o.seq = a.seq
      """;

  private final Connections connections;
  private final Broker broker;
  private final Map<String, Long> stopped = new HashMap<>();

  Relay(Connections connections, Broker broker) {
    this.connections = connections;
    this.broker = broker;
  }

  @Override
  public void run() {
    while (!Thread.currentThread().isInterrupted()) {
      try (Connection connection = connections.open()) {
        while (!takesTheLead(connection)) {
          Thread.sleep(AFTER_A_FAILURE);
        }
        while (true) {
          Thread.sleep(pauseAfter(relayOnce(connection)));
        }
      } catch (InterruptedException stopped) {
        Thread.currentThread().interrupt();
      } catch (SQLException | RuntimeException outage) {
        LOG.atWarn()
            .setCause(outage)
            .addKeyValue("channel", broker.channel())
            .log("the relay starts again");
        rest();
      }
    }
  }

  boolean takesTheLead(Connection connection) throws SQLException {
    try (PreparedStatement lead = connection.prepareStatement(LEAD)) {
      lead.setString(1, broker.channel());
      try (ResultSet answer = lead.executeQuery()) {
        return answer.next() && answer.getBoolean(1);
      }
    }
  }

  Outcome relayOnce(Connection connection) throws SQLException {
    List<Broker.Row> rows = new ArrayList<>();
    boolean more = readWaiting(connection, rows);
    if (rows.isEmpty()) {
      return Outcome.IDLE;
    }
    Broker.Answers answers = broker.send(rows);
    mark(connection, answers);
    long later = System.nanoTime() + WITHOUT_A_STOPPED_DESTINATION.toNanos();
    answers.stopped().forEach(destination -> stopped.put(destination, later));
    if (answers.sent().size() < rows.size()) {
      LOG.atWarn()
          .addKeyValue("channel", broker.channel())
          .log("{} of {} rows wait", rows.size() - answers.sent().size(), rows.size());
      broker.repair();
      return Outcome.STUCK;
    }
    return more ? Outcome.BUSY : Outcome.IDLE;
  }

  private static Duration pauseAfter(Outcome outcome) {
    return switch (outcome) {
      case BUSY -> Duration.ZERO;
      case IDLE -> BETWEEN_POLLS;
      case STUCK -> AFTER_A_FAILURE;
    };
  }

  private boolean readWaiting(Connection connection, List<Broker.Row> rows) throws SQLException {
    boolean enough = false;
    stopped.values().removeIf(until -> until - System.nanoTime() <= 0);
    try (PreparedStatement read = connection.prepareStatement(WAITING)) {
      read.setString(1, broker.channel());
      read.setArray(2, connection.createArrayOf("text", stopped.keySet().toArray()));
      read.setInt(3, BATCH);
      read.setInt(4, ENOUGH_BYTES);
      read.setInt(5, ENOUGH_BYTES);
      try (ResultSet row = read.executeQuery()) {
        while (row.next()) {
          rows.add(
              new Broker.Row(
                  row.getLong(1),
                  row.getObject(2, UUID.class),
                  row.getObject(3, UUID.class),
                  row.getString(4),
                  row.getString(5),
                  row.getString(6),
                  row.getInt(7),
                  row.getString(8)));
          enough = row.getBoolean(9);
        }
      }
    }
    return enough || rows.size() == BATCH;
  }

  private static void mark(Connection connection, Broker.Answers answers) throws SQLException {
    List<Long> rows = new ArrayList<>(answers.sent());
    List<String> reasons = new ArrayList<>();
    rows.forEach(sent -> reasons.add(null));
    for (Map.Entry<Long, String> refused : answers.refused().entrySet()) {
      rows.add(refused.getKey());
      reasons.add(refused.getValue());
    }
    if (rows.isEmpty()) {
      return;
    }
    try (PreparedStatement mark = connection.prepareStatement(MARK)) {
      mark.setInt(1, TRIES);
      mark.setArray(2, connection.createArrayOf("bigint", rows.toArray()));
      mark.setArray(3, connection.createArrayOf("text", reasons.toArray()));
      mark.executeUpdate();
    }
  }

  private static void rest() {
    try {
      Thread.sleep(AFTER_A_FAILURE);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }
}
