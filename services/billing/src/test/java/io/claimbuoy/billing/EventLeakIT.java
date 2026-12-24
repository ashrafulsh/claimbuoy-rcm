package io.claimbuoy.billing;

import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.testkit.SignedTokens;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class EventLeakIT {

  private static final String ROOT = "/api/billing/v1/";
  private static final String NAME = "Zebulon Quarrymaker";
  private static final String PASSWORD = "first-password-zq";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private ConsumerFactory<String, String> consumers;

  @Test
  void noTopicCarriesANameAnAddressOrAPassword() {
    String username = "zq." + UUID.randomUUID().toString().substring(0, 8);
    String email = username + "@claimbuoy.example";
    Map<String, Object> person =
        Map.of("username", username, "name", NAME, "email", email, "password", PASSWORD);
    Office office = new Office(database, transactions);
    Api admin = new Api(port, office.with("TENANT_ADMIN").token());

    Api.Answer tenant =
        admin
            .as(SignedTokens.LOCAL.platformAdmin())
            .post(ROOT + "tenants", Map.of("name", "Tenant of Zebulon", "administrator", person));
    UUID practice =
        admin
            .post(
                ROOT + "practices",
                Map.of("code", "ZQP", "name", "Practice", "npi", "9000000015", "timeZone", "UTC"))
            .id();

    assertThat(tenant.status()).as(tenant.body().toString()).isEqualTo(201);
    List<String> events = new ArrayList<>();
    try (Consumer<String, String> reader = consumers.createConsumer("leak", "leak")) {
      Set<TopicPartition> everything =
          reader.listTopics().entrySet().stream()
              .filter(topic -> topic.getKey().startsWith("cb."))
              .flatMap(topic -> topic.getValue().stream())
              .map(place -> new TopicPartition(place.topic(), place.partition()))
              .collect(toSet());
      reader.assign(everything);
      reader.seekToBeginning(everything);
      await()
          .atMost(Duration.ofSeconds(30))
          .until(
              () -> {
                StreamSupport.stream(reader.poll(Duration.ofMillis(200)).spliterator(), false)
                    .map(event -> event.topic() + event.headers() + event.key() + event.value())
                    .forEach(events::add);
                return Set.of("TENANT_ADDED", "PERSON_ADDED", "PRACTICE_ADDED").stream()
                        .allMatch(action -> events.stream().anyMatch(one -> one.contains(action)))
                    && events.stream()
                        .anyMatch(one -> one.contains("TenantChanged") && has(one, tenant.id()))
                    && events.stream()
                        .anyMatch(one -> one.contains("PracticeChanged") && has(one, practice));
              });
    }
    assertThat(events)
        .allSatisfy(
            event ->
                assertThat(event).doesNotContain("Zebulon", "Quarrymaker", username, PASSWORD));
  }

  private static boolean has(String event, UUID id) {
    return event.contains(id.toString());
  }
}
