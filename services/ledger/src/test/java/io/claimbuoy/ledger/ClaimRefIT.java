package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.testkit.EventContract;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.BeforeEach;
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
class ClaimRefIT {

  private static final String TOPIC = "cb.billing.claim.v1";
  private static final String CLAIMS = "select claim_id || ' ' || order_no from claim_ref";
  private static final String LINES =
      """
      select line_no || ' ' || code || ' ' || charge_cents || ' ' || coalesce(expected_cents::text, '-')
        from claim_line_ref order by line_no
      """;
  private static final String NUMBERS =
      "select pcn || ' ' || seq || ' ' || frequency from claim_pcn_ref order by seq";

  @Autowired private KafkaTemplate<String, String> kafka;
  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  @Autowired private Journal journal;

  private final UUID claim = UUID.randomUUID();
  private Books books;

  @BeforeEach
  void openTheBooks() {
    books = new Books(database, transaction, journal);
  }

  @Test
  void aClaimAndItsNumbersAreKnownOnce() {
    String created = created();
    String first = submitted(1, "0123456789ABCDEFG", "1");
    publish(created);
    publish(created);
    publish(first);
    publish(first);
    publish(created());
    publish(submitted(2, "GFEDCBA9876543210", "7"));

    awaitRows(NUMBERS, "0123456789ABCDEFG 1 1", "GFEDCBA9876543210 2 7");
    awaitRows(CLAIMS, claim + " 1");
    assertThat(books.rows(LINES)).containsExactly("1 ZZ101 15000 10000", "2 ZZ102 9000 -");
  }

  private void awaitRows(String query, String... rows) {
    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(() -> assertThat(books.rows(query)).containsExactly(rows));
  }

  private String created() {
    return event(
        "ClaimCreated",
        Map.of(
            "claimId",
            claim,
            "practiceId",
            books.practice,
            "encounterId",
            UUID.randomUUID(),
            "patientId",
            UUID.randomUUID(),
            "coverageId",
            UUID.randomUUID(),
            "payerId",
            books.payer,
            "orderNo",
            1,
            "serviceDate",
            "2026-12-01",
            "chargeCents",
            24000,
            "lines",
            List.of(
                Map.of(
                    "claimLineId",
                    line(1),
                    "chargeLineId",
                    UUID.randomUUID(),
                    "lineNo",
                    1,
                    "code",
                    "ZZ101",
                    "chargeCents",
                    15000,
                    "expectedCents",
                    10000),
                Map.of(
                    "claimLineId",
                    line(2),
                    "chargeLineId",
                    UUID.randomUUID(),
                    "lineNo",
                    2,
                    "code",
                    "ZZ102",
                    "chargeCents",
                    9000))));
  }

  private UUID line(int number) {
    return new UUID(claim.getMostSignificantBits(), claim.getLeastSignificantBits() ^ number);
  }

  private String submitted(int seq, String pcn, String frequency) {
    return event(
        "ClaimSubmitted",
        Map.of(
            "claimId",
            claim,
            "practiceId",
            books.practice,
            "submissionId",
            UUID.randomUUID(),
            "batchId",
            UUID.randomUUID(),
            "seq",
            seq,
            "pcn",
            pcn,
            "frequency",
            frequency,
            "at",
            Instant.now().toString()));
  }

  private String event(String type, Map<String, Object> payload) {
    return JsonMapper.shared()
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
                books.tenant,
                "practiceId",
                books.practice,
                "payload",
                payload));
  }

  private void publish(String event) {
    assertThat(EventContract.faults(TOPIC, event)).isEmpty();
    kafka.send(TOPIC, 0, books.tenant + ":" + claim, event);
    kafka.flush();
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Topics {

    @Bean
    NewTopic claims() {
      return new NewTopic(TOPIC, 6, (short) 1);
    }
  }
}
