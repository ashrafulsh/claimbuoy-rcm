package io.claimbuoy.platform.messaging;

import static io.claimbuoy.testkit.LocalService.KAFKA;
import static io.claimbuoy.testkit.LocalService.POSTGRES;
import static io.claimbuoy.testkit.LocalService.RABBIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.testkit.LocalServices;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ContextConfiguration;

@AutoConfigureRestTestClient
@SpringBootTest(classes = ProbeApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = MessagingTest.Services.class)
public abstract class MessagingTest {

  public static final class Services extends LocalServices {
    public Services() {
      super(POSTGRES, KAFKA, RABBIT);
    }
  }

  protected static final Duration PATIENCE = Duration.ofSeconds(20);

  @Autowired Outbox outbox;
  @Autowired Effects effects;
  @Autowired protected JdbcClient database;
  @Autowired Relays relays;
  @Autowired Relay.Connections connections;
  @Autowired DeadLetters letters;
  @Autowired KafkaTemplate<String, String> kafkaTemplate;
  @Autowired private JdbcConnectionDetails details;

  @Value("${postgres_ledger_owner}")
  private String ownerPassword;

  @AfterEach
  void bringEverythingBack() {
    KAFKA.resume();
    RABBIT.resume();
    POSTGRES.resume();
    relays.start();
  }

  List<UUID> publish(List<Message> events) {
    return effects.in(
        Effects.TENANT,
        () -> {
          outbox.publish(events);
          return written(events);
        });
  }

  List<UUID> enqueue(List<Message> jobs) {
    return effects.in(
        Effects.TENANT,
        () -> {
          outbox.enqueue(jobs);
          return written(jobs);
        });
  }

  private List<UUID> written(List<Message> messages) {
    return database
        .sql(
            """
            select id from (
              select id, seq from outbox where xid = pg_current_xact_id() order by seq desc limit ?)
             as mine order by seq
            """)
        .param(messages.size())
        .query(UUID.class)
        .list();
  }

  long waiting(List<UUID> messages) {
    return effects.in(
        Effects.TENANT,
        () ->
            database
                .sql("select count(*) from outbox where sent_at is null and id = any(?)")
                .param(messages.toArray(UUID[]::new))
                .query(Long.class)
                .single());
  }

  void awaitSent(List<UUID> messages, Duration limit) {
    await().atMost(limit).until(() -> waiting(messages) == 0);
  }

  List<UUID> publishIn(UUID tenant, List<Message> events) {
    return effects.in(
        tenant,
        () -> {
          outbox.publish(events);
          return written(events);
        });
  }

  void awaitNumbers(UUID entity, Integer... numbers) {
    await()
        .atMost(PATIENCE)
        .untilAsserted(() -> assertThat(effects.numbers("facts", entity)).containsExactly(numbers));
  }

  void awaitState(String reader, UUID event, String state) {
    await().atMost(PATIENCE).until(() -> state.equals(stateOf(reader, event)));
  }

  String stateOf(String reader, UUID event) {
    return effects.in(
        Effects.TENANT,
        () ->
            database
                .sql("select state from inbox where consumer = ? and event_id = ?")
                .params("ledger." + reader, event)
                .query(String.class)
                .optional()
                .orElse(""));
  }

  Optional<UUID> firstParked(UUID entity) {
    return effects.in(
        Effects.TENANT,
        () ->
            database
                .sql(
                    """
                    select event_id from inbox where parked_key = ? and state = 'PARKED'
                     order by kept_offset limit 1
                    """)
                .param(Effects.TENANT + ":" + entity)
                .query(UUID.class)
                .optional());
  }

  ProducerRecord<String, String> recordOf(UUID event) {
    record Row(String destination, String key, String body) {}
    Row row =
        effects.in(
            Effects.TENANT,
            () ->
                database
                    .sql(
                        """
                        select destination, msg_key as key, payload::text as body from outbox
                         where id = ?
                        """)
                    .param(event)
                    .query(Row.class)
                    .single());
    return new ProducerRecord<>(row.destination(), row.key(), row.body());
  }

  protected void asOwner(UUID tenant, String... statements) {
    DriverManagerDataSource owner =
        new DriverManagerDataSource(details.getJdbcUrl(), "ledger_owner", ownerPassword);
    String all =
        "begin; set local app.practice_scope = '*'; set local app.tenant_id = '" + tenant + "'; ";
    JdbcClient.create(owner).sql(all + String.join("; ", statements) + "; commit").update();
  }

  static void pause(Duration time) {
    try {
      Thread.sleep(time);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }
}
