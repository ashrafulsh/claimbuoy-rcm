package io.claimbuoy.platform.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.messaging.MessagingTest;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class RotationJobIT extends MessagingTest {

  private static final SealedColumn WORD = new SealedColumn("probe_secret", "word");
  private static final int ROWS = 2000;
  private static final int KILLED_AT = 700;

  private final UUID tenant = UUID.randomUUID();
  private final List<UUID> rows =
      IntStream.range(0, ROWS).mapToObj(row -> UUID.randomUUID()).toList();

  @Autowired private TenantKeys keys;
  @Autowired private FieldCipher cipher;
  @Autowired private TransactionTemplate transaction;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private JdbcTemplate template;
  @Autowired private Clock clock;
  @Autowired private Audit audit;

  @BeforeEach
  void fill() {
    inTenant(
        () ->
            template.batchUpdate(
                "insert into probe_secret (id, tenant_id, word) values (?, ?, ?)",
                rows.stream()
                    .map(
                        row ->
                            new Object[] {
                              row, tenant, cipher.seal(WORD, row, "word of " + row).sealed()
                            })
                    .toList()));
  }

  @Test
  void resumesAfterKill() {
    KeyRotation rotation = rotation(cipher, clock);
    TenantContext.run(scope(), rotation::begin);
    AtomicInteger opened = new AtomicInteger();
    FieldCipher killed =
        new FieldCipher(
            "ledger",
            () -> keys.active(KeyPurpose.FIELD),
            version -> {
              if (opened.incrementAndGet() > KILLED_AT) {
                throw new IllegalStateException("killed");
              }
              return keys.of(KeyPurpose.FIELD, version);
            });
    assertThatThrownBy(() -> TenantContext.run(scope(), rotation(killed, clock)::work))
        .hasMessage("killed");
    assertThat(onVersion(2)).isEqualTo(KeyRotation.SLICE);

    TenantContext.run(scope(), rotation::work);

    assertThat(onVersion(1)).isZero();
    assertThat(onVersion(2)).isEqualTo(ROWS);
    assertThat(rotation.pending()).isZero();
    assertThat(readable()).isEqualTo(ROWS);
  }

  @Test
  void aKeyRetiresOnlyWhenNoWriterCanStillUseIt() {
    TenantContext.run(scope(), rotation(cipher, clock)::begin);

    TenantContext.run(scope(), rotation(cipher, clock)::work);
    assertThat(states()).containsExactly("1 RETIRING", "2 ACTIVE");

    Clock later = Clock.offset(clock, Duration.ofMinutes(21));
    TenantContext.run(scope(), rotation(cipher, later)::work);
    assertThat(states()).containsExactly("1 RETIRED", "2 ACTIVE");
    assertThat(rotated()).containsExactly("{\"purpose\": \"FIELD\", \"version\": 1}");
  }

  @Test
  void aRowThatSomebodyHoldsWaitsForTheNextRun() {
    KeyRotation rotation = rotation(cipher, clock);
    TenantContext.run(scope(), rotation::begin);
    inTenant(
        () -> {
          template.queryForList(
              "select id from probe_secret where id = ? for update", rows.getFirst());
          Thread other =
              Thread.ofPlatform().start(() -> TenantContext.run(scope(), rotation::work));
          join(other);
          assertThat(rotation.pending()).isEqualTo(1);
          return null;
        });

    TenantContext.run(scope(), rotation::work);

    assertThat(onVersion(1)).isZero();
    assertThat(rotation.pending()).isZero();
  }

  private static void join(Thread other) {
    try {
      other.join();
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }

  private KeyRotation rotation(FieldCipher with, Clock now) {
    return new KeyRotation(template, transactions, keys, with, List.of(WORD), audit, now);
  }

  private List<String> rotated() {
    return inTenant(
        () ->
            template.queryForList(
                "select detail::text from audit_log where tenant_id = ? and action = 'KEY_ROTATED'",
                String.class,
                tenant));
  }

  private long onVersion(int version) {
    return inTenant(
        () ->
            template.queryForObject(
                "select count(*) from probe_secret where get_byte(word, 4) = ?",
                Long.class,
                version));
  }

  private long readable() {
    record Word(UUID id, byte[] word) {}
    List<Word> words =
        inTenant(() -> database.sql("select id, word from probe_secret").query(Word.class).list());
    return TenantContext.<Long, RuntimeException>call(
        scope(),
        () ->
            words.stream()
                .filter(
                    word ->
                        cipher
                            .open(WORD, word.id(), new SensitiveString(word.word()))
                            .equals("word of " + word.id()))
                .count());
  }

  private List<String> states() {
    return inTenant(
        () ->
            template.queryForList(
                """
                select version || ' ' || state from data_key where purpose = 'field'
                 order by version
                """,
                String.class));
  }

  private <T> T inTenant(Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        scope(), () -> transaction.execute(status -> work.get()));
  }

  private TenantScope scope() {
    return TenantScope.wholeTenant(tenant);
  }
}
