package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.EventContract;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@ContextConfiguration(initializers = LedgerServices.class)
class PatientAccountIT {

  private static final String TOPIC = "cb.billing.patient.v1";

  private final UUID tenant = UUID.randomUUID();
  private final UUID practice = UUID.randomUUID();
  private final UUID patient = UUID.randomUUID();

  @Autowired private KafkaTemplate<String, String> kafka;
  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;

  @Test
  void createdOnce() {
    String first = event(patient, "P00000001", "ACTIVE", 0);

    publish(patient, first);
    awaitAccounts("P00000001 ACTIVE 0");
    publish(patient, first);
    publish(patient, event(patient, "P00000001", "ACTIVE", 0));
    markTheEnd();

    awaitAccounts("P00000001 ACTIVE 0", "P00000002 ACTIVE 0");
  }

  @Test
  void theNewestStateStays() {
    publish(patient, event(patient, "P00000001", "INACTIVE", 2));
    publish(patient, event(patient, "P00000001", "ACTIVE", 1));
    markTheEnd();

    awaitAccounts("P00000001 INACTIVE 2", "P00000002 ACTIVE 0");
  }

  private void markTheEnd() {
    UUID last = UUID.randomUUID();
    kafka.send(
        TOPIC, partition(patient), tenant + ":" + last, event(last, "P00000002", "ACTIVE", 0));
    kafka.flush();
  }

  private void publish(UUID id, String event) {
    assertThat(EventContract.faults(TOPIC, event)).isEmpty();
    kafka.send(TOPIC, partition(id), tenant + ":" + id, event);
    kafka.flush();
  }

  private static int partition(UUID id) {
    return Math.floorMod(id.hashCode(), 6);
  }

  private String event(UUID id, String number, String status, int version) {
    return JsonMapper.shared()
        .writeValueAsString(
            Map.of(
                "eventId",
                UUID.randomUUID(),
                "eventType",
                "PatientChanged",
                "schemaVersion",
                1,
                "occurredAt",
                Instant.now(),
                "tenantId",
                tenant,
                "practiceId",
                practice,
                "payload",
                Map.of(
                    "patientId", id,
                    "number", number,
                    "birthYear", 1980,
                    "status", status,
                    "version", version,
                    "sealed", "bm90aGluZw==")));
  }

  private void awaitAccounts(String... expected) {
    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(() -> assertThat(accounts()).containsExactly(expected));
  }

  private List<String> accounts() {
    return TenantContext.<List<String>, RuntimeException>call(
        TenantScope.wholeTenant(tenant),
        () ->
            transaction.execute(
                status ->
                    database
                        .sql(
                            """
                            select number || ' ' || status || ' ' || version
                              from patient_account order by number
                            """)
                        .query(String.class)
                        .list()));
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Topics {

    @Bean
    NewTopic patients() {
      return new NewTopic(TOPIC, 6, (short) 1);
    }
  }
}
