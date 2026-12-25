package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerRecord;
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
class ReferenceTablesIT {

  private static final String TOPIC = "cb.billing.reference.v1";
  private static final Duration PATIENCE = Duration.ofSeconds(30);

  private final UUID tenant = UUID.randomUUID();
  private final UUID payer = UUID.randomUUID();

  @Autowired private KafkaTemplate<String, String> kafka;
  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;

  @Test
  void theNewestRulesReplaceTheOlderOnes() {
    publish(payer(1, rule("2026-01-01", null, 30)));
    awaitRows(RULES, "[2026-01-01,) 30");

    publish(payer(3, rule("2026-01-01", "2026-06-30", 30), rule("2026-07-01", null, 60)));
    awaitRows(RULES, "[2026-01-01,2026-07-01) 30", "[2026-07-01,) 60");

    publish(payer(2));
    publish(role(UUID.randomUUID(), "ZZ099", "DENIAL", 0));
    awaitRows(ROLES, "ZZ099 DENIAL");
    awaitRows(PAYERS, "ZZPAY01 v3");
    awaitRows(RULES, "[2026-01-01,2026-07-01) 30", "[2026-07-01,) 60");
  }

  @Test
  void manyStatesInOneBatchLeaveTheNewest() {
    publish(payer(1), payer(2, rule("2026-01-01", null, 30)), payer(3));
    awaitRows(PAYERS, "ZZPAY01 v3");
    assertThat(rows(RULES)).isEmpty();
  }

  @Test
  void aReasonKeepsItsNewestRole() {
    UUID mapping = UUID.randomUUID();

    publish(role(mapping, "ZZ001", "DENIAL", 1), role(mapping, "ZZ001", "CONTRACTUAL", 2));
    awaitRows(ROLES, "ZZ001 CONTRACTUAL");
    publish(role(mapping, "ZZ001", "DENIAL", 1), role(UUID.randomUUID(), "ZZ002", "DENIAL", 0));

    awaitRows(ROLES, "ZZ001 CONTRACTUAL", "ZZ002 DENIAL");
  }

  private static final String PAYERS =
      "select electronic_id || ' v' || version from payer_ref order by 1";
  private static final String RULES =
      "select effective || ' ' || overpayment_days from payer_rule_ref order by effective";
  private static final String ROLES =
      "select reason_code || ' ' || role from role_map_ref order by 1";

  private ProducerRecord<String, String> payer(int version, Object... rules) {
    return event(
        "PayerChanged",
        payer,
        Map.of(
            "payerId", payer,
            "electronicId", "ZZPAY01",
            "name", "Demo Health",
            "kind", "COMMERCIAL",
            "status", "ACTIVE",
            "rules", List.of(rules),
            "version", version));
  }

  private static Map<String, Object> rule(String first, String last, int overpaymentDays) {
    Map<String, Object> rule =
        new HashMap<>(
            Map.of(
                "ruleId",
                UUID.randomUUID(),
                "firstDay",
                first,
                "overpaymentDays",
                overpaymentDays,
                "omitsPatientShareInReversal",
                false));
    rule.put("lastDay", last);
    return rule;
  }

  private ProducerRecord<String, String> role(
      UUID mapping, String reason, String role, int version) {
    return event(
        "RoleMapChanged",
        mapping,
        Map.of(
            "mappingId", mapping,
            "group", "PROVIDER",
            "reasonCode", reason,
            "role", role,
            "version", version));
  }

  private ProducerRecord<String, String> event(
      String type, UUID entity, Map<String, Object> payload) {
    return new ProducerRecord<>(
        TOPIC,
        tenant + ":" + entity,
        JsonMapper.shared()
            .writeValueAsString(
                Map.of(
                    "eventId",
                    UUID.randomUUID(),
                    "eventType",
                    type,
                    "schemaVersion",
                    1,
                    "occurredAt",
                    Instant.now(),
                    "tenantId",
                    tenant,
                    "payload",
                    payload)));
  }

  private void publish(ProducerRecord<?, ?>... events) {
    for (ProducerRecord<?, ?> event : events) {
      kafka.send(new ProducerRecord<>(TOPIC, (String) event.key(), (String) event.value()));
    }
    kafka.flush();
  }

  private void awaitRows(String query, String... expected) {
    await().atMost(PATIENCE).untilAsserted(() -> assertThat(rows(query)).containsExactly(expected));
  }

  private List<String> rows(String query) {
    return in(() -> database.sql(query).query(String.class).list());
  }

  private <T> T in(Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        TenantScope.wholeTenant(tenant), () -> transaction.execute(status -> work.get()));
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Topics {

    @Bean
    NewTopic reference() {
      return new NewTopic(TOPIC, 6, (short) 1);
    }
  }
}
