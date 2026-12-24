package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.FACTS;
import static io.claimbuoy.platform.messaging.ProbeApplication.WORK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.testkit.RoundTrips;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class RelayBatchIT extends MessagingTest {

  @Autowired private KafkaBroker kafka;
  @Autowired private RabbitBroker rabbit;
  @Autowired private CachingConnectionFactory rabbitConnections;

  @Test
  void oneRowAndAFullBatchNeedTheSameRoundTrips() throws SQLException {
    relays.stop();
    List<Integer> sizes = new ArrayList<>();
    Broker counted =
        RelayIT.broker(
            rows -> {
              sizes.add(rows.size());
              return kafka.send(rows);
            });
    RoundTrips trips = new RoundTrips();
    Relay relay = new Relay(connections, counted);
    try (Connection own = connections.open();
        Connection connection = trips.watching(only(own)).getConnection()) {
      awaitReadable(own);
      await()
          .until(
              () -> {
                sizes.clear();
                relay.relayOnce(connection);
                return sizes.isEmpty();
              });
      publish(Effects.numbered(FACTS, UUID.randomUUID(), 1));
      awaitReadable(own);
      int one = trips.during(() -> relay.relayOnce(connection));
      publish(Effects.numbered(FACTS, UUID.randomUUID(), Relay.BATCH));
      awaitReadable(own);
      int full = trips.during(() -> relay.relayOnce(connection));

      assertThat(sizes).containsExactly(1, Relay.BATCH);
      assertThat(full).isEqualTo(one).isEqualTo(2);
    }
  }

  @Test
  void aBatchOfJobsNeedsOneChannel() throws SQLException {
    relays.stop();
    AtomicInteger opened = new AtomicInteger();
    rabbitConnections.addChannelListener((channel, transactional) -> opened.incrementAndGet());
    List<UUID> jobs = enqueue(Effects.numbered(WORK, UUID.randomUUID(), Relay.BATCH));

    try (Connection connection = connections.open()) {
      new Relay(connections, rabbit).relayOnce(connection);
    }

    assertThat(waiting(jobs)).isZero();
    assertThat(opened.get()).isLessThanOrEqualTo(1);
  }

  @Test
  void largeRowsAreNotReadAllAtOnce() throws SQLException {
    relays.stop();
    List<UUID> events =
        publish(
            Stream.generate(
                    () ->
                        new Message(
                            FACTS,
                            ProbeApplication.NOTED,
                            UUID.randomUUID(),
                            null,
                            Map.of("text", "x".repeat(200 * 1024))))
                .limit(100)
                .toList());
    List<UUID> sent = new ArrayList<>();
    List<Integer> sizes = new ArrayList<>();
    Broker takesAll =
        RelayIT.broker(
            rows -> {
              Broker.Answers answers = new Broker.Answers();
              rows.forEach(row -> answers.sent().add(row.seq()));
              rows.forEach(row -> sent.add(row.id()));
              sizes.add(rows.stream().mapToInt(row -> row.body().length()).sum());
              return answers;
            });

    try (Connection connection = connections.open()) {
      Relay relay = new Relay(connections, takesAll);
      while (relay.relayOnce(connection) == Relay.Outcome.BUSY) {
        assertThat(sizes).hasSizeLessThan(100);
      }
    }

    assertThat(sent).containsSubsequence(events);
    assertThat(sizes).hasSizeGreaterThan(1).allMatch(size -> size < 9 * 1024 * 1024);
  }

  private static void awaitReadable(Connection connection) {
    await()
        .until(
            () ->
                JdbcClient.create(only(connection))
                    .sql(
                        """
                        select not exists (
                          select from outbox
                           where sent_at is null and xid >= pg_snapshot_xmin(pg_current_snapshot()))
                        """)
                    .query(Boolean.class)
                    .single());
  }

  private static DataSource only(Connection connection) {
    return new SingleConnectionDataSource(connection, true);
  }
}
