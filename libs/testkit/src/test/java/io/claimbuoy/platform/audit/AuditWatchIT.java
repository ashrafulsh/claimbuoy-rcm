package io.claimbuoy.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

class AuditWatchIT extends AuditTest {

  private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);

  private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

  @Autowired private PlatformTransactionManager transactions;
  @Autowired private Clock clock;
  @TempDir private Path folder;

  private Anchors anchors;

  @BeforeEach
  void fourEntries() {
    anchors = new Anchors(folder.toString());
    rename(4);
  }

  @Test
  void aWholeChainIsWellAndABrokenOneIsNot() {
    AuditWatch today = watch(clock);
    assertThat(state()).isNaN();
    today.look();
    assertThat(state()).isEqualTo(1);

    asOwner("update audit_log set action = 'PRACTICE_ADDED' where seq = 2");
    today.look();
    assertThat(state()).as("one look a day is enough").isEqualTo(1);
  }

  @Test
  void aBrokenChainIsLookedAtAgainUntilItIsWhole() {
    AuditWatch watch = watch(clock);
    asOwner("update audit_log set outcome = 'DENIED' where seq = 2");
    watch.look();
    assertThat(state()).isZero();

    asOwner("update audit_log set outcome = 'OK' where seq = 2");
    watch.look();
    assertThat(state()).isEqualTo(1);
  }

  @Test
  void theNextDayIsLookedAtAgain() {
    AtomicInteger days = new AtomicInteger();
    AuditWatch watch =
        watch(
            new Clock() {
              @Override
              public ZoneId getZone() {
                return clock.getZone();
              }

              @Override
              public Clock withZone(ZoneId zone) {
                return this;
              }

              @Override
              public Instant instant() {
                return clock.instant().plus(Duration.ofDays(days.get()));
              }
            });
    watch.look();
    asOwner("update audit_log set action = 'PRACTICE_ADDED' where seq = 2");
    days.set(1);
    watch.look();

    assertThat(state()).isZero();
  }

  @Test
  void anAnchorOfALostChainIsMissed() {
    Map<String, Object> last = entries().getLast();
    anchors.write(
        MONDAY,
        List.of(
            new AuditVerifier.Anchor(
                "ledger", tenant, 4, HexFormat.of().formatHex((byte[]) last.get("hash")))));
    AuditWatch watch =
        new AuditWatch("ledger", verifier, anchors, List::of, transactions, clock, metrics);
    asOwner("delete from audit_log", "delete from audit_chain_head");

    watch.look();

    assertThat(state()).isZero();
  }

  @Test
  void anUnreadableAnchorIsAFailureAndNotAnAnswer() throws Exception {
    Files.writeString(folder.resolve("2027-01-04.json"), "{");

    watch(clock).look();

    assertThat(state()).isNaN();
    assertThat(metrics.get("cb.schedule.failed").tag("schedule", "audit-watch").counter().count())
        .isEqualTo(1);
  }

  @Test
  void aTenantThatCannotBeCheckedHidesNoOther() {
    PlatformTransactionManager failsForTheSystem =
        new PlatformTransactionManager() {
          @Override
          public TransactionStatus getTransaction(TransactionDefinition wanted) {
            if (TenantContext.require().tenant().equals(TenantScope.SYSTEM)) {
              throw new CannotCreateTransactionException("failed on purpose");
            }
            return transactions.getTransaction(wanted);
          }

          @Override
          public void commit(TransactionStatus status) {
            transactions.commit(status);
          }

          @Override
          public void rollback(TransactionStatus status) {
            transactions.rollback(status);
          }
        };
    asOwner("update audit_log set detail = '[]' where seq = 2");

    new AuditWatch(
            "ledger", verifier, anchors, () -> List.of(tenant), failsForTheSystem, clock, metrics)
        .look();

    assertThat(state()).isZero();
    assertThat(metrics.get("cb.schedule.failed").tag("schedule", "audit-watch").counter().count())
        .isEqualTo(1);
  }

  private AuditWatch watch(Clock time) {
    return new AuditWatch(
        "ledger", verifier, anchors, () -> List.of(tenant), transactions, time, metrics);
  }

  private double state() {
    return metrics.get("cb.audit.chain.ok").tag("service", "ledger").gauge().value();
  }
}
