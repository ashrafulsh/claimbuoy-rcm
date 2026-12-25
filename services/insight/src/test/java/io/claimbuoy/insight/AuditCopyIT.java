package io.claimbuoy.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.insight.application.AuditCopy;
import io.claimbuoy.insight.application.AuditCopyStore;
import io.claimbuoy.insight.application.DailyAnchor;
import io.claimbuoy.platform.audit.Anchors;
import io.claimbuoy.platform.audit.AuditVerifier.Anchor;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import io.claimbuoy.platform.reference.TenantRefs;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ContextConfiguration(initializers = InsightServices.class)
class AuditCopyIT {

  private static final String TOPIC = "cb.audit.entry.v1";

  @TempDir private static Path folder;

  private final UUID tenant = UUID.randomUUID();

  @Autowired private Outbox outbox;
  @Autowired private AuditCopyStore copies;
  @Autowired private DailyAnchor daily;
  @Autowired private Anchors anchors;
  @Autowired private TenantRefs tenants;
  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;

  @DynamicPropertySource
  static void keepAnchors(DynamicPropertyRegistry settings) {
    settings.add("AUDIT_ANCHORS", folder::toString);
  }

  @Test
  void entriesOfTenantsAndOfTheSystemArriveInTheCopy() {
    publish(tenant, 3);
    publish(TenantScope.SYSTEM, 2);

    await().atMost(Duration.ofSeconds(30)).until(() -> last(tenant).equals(List.of(anchor(3))));
    await()
        .atMost(Duration.ofSeconds(30))
        .until(() -> last(TenantScope.SYSTEM).stream().anyMatch(one -> one.seq() >= 2));
  }

  @Test
  void whatWasWrittenFirstStays() {
    in(tenant, () -> add(copy(1, "aa")));
    in(tenant, () -> add(copy(1, "bb"), copy(2, "cc")));

    assertThat(
            in(
                tenant,
                () ->
                    database
                        .sql("select encode(hash, 'hex') from audit_copy order by seq")
                        .query(String.class)
                        .list()))
        .containsExactly("aa".repeat(32), "cc".repeat(32));
  }

  @Test
  void theAnchorOfADayHoldsTheLastEntryOfEachChain() {
    in(
        tenant,
        () -> {
          tenants.ensureTenant(tenant);
          return add(copy(1, "aa"), copy(2, "bb"));
        });

    daily.write();
    in(tenant, () -> add(copy(3, "cc")));
    daily.write();

    assertThat(anchors.all())
        .filteredOn(anchor -> anchor.tenant().equals(tenant))
        .containsExactly(new Anchor("edi", tenant, 2, "bb".repeat(32)));
  }

  private boolean add(AuditCopy... entries) {
    copies.add(List.of(entries));
    return true;
  }

  private static AuditCopy copy(long seq, String hash) {
    return new AuditCopy(
        "edi", seq, Instant.EPOCH, null, "NOTHING", "NOBODY", null, null, "OK", hash.repeat(32));
  }

  private Anchor anchor(int number) {
    return new Anchor("insight", tenant, number, "%02x".formatted(number).repeat(32));
  }

  private List<Anchor> last(UUID of) {
    return in(of, copies::lastOfEachService);
  }

  private void publish(UUID of, int entries) {
    in(
        of,
        () -> {
          outbox.publish(IntStream.rangeClosed(1, entries).mapToObj(AuditCopyIT::entry).toList());
          return true;
        });
  }

  private static Message entry(int number) {
    return new Message(
        TOPIC,
        "AuditRecorded",
        "insight",
        null,
        Map.of(
            "service",
            "insight",
            "seq",
            number,
            "at",
            Instant.now(),
            "action",
            "PRACTICE_CHANGED",
            "entityType",
            "PRACTICE",
            "outcome",
            "OK",
            "hash",
            "%02x".formatted(number).repeat(32)));
  }

  private <T> T in(UUID of, Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        TenantScope.wholeTenant(of), () -> transaction.execute(status -> work.get()));
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Topics {

    @Bean
    NewTopic entries() {
      return new NewTopic(TOPIC, 6, (short) 1);
    }
  }
}
