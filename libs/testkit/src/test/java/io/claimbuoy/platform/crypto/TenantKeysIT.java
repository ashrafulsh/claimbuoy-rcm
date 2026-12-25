package io.claimbuoy.platform.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.platform.messaging.MessagingTest;
import io.claimbuoy.platform.reference.TenantRefs;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class TenantKeysIT extends MessagingTest {

  private static final SealedColumn WORD = new SealedColumn("probe_secret", "word");

  private final UUID tenant = UUID.randomUUID();
  private final UUID row = UUID.randomUUID();

  @Autowired private TenantKeys keys;
  @Autowired private FieldCipher cipher;
  @Autowired private BlindIndex index;
  @Autowired private MasterKey master;
  @Autowired private TenantRefs tenants;
  @Autowired private TransactionTemplate transaction;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private JdbcTemplate template;
  @Autowired private Clock clock;

  @Test
  void aNewTenantHasFourKeysAndAnEmptyChain() {
    inTenant(() -> transaction.executeWithoutResult(status -> tenants.ensureTenant(tenant)));

    assertThat(keysOf(tenant)).containsExactly("blind 1", "field 1", "file 1", "transit 1");
    assertThat(ask("select seq || ' ' || encode(hash, 'hex') from audit_chain_head"))
        .containsExactly("0 " + "00".repeat(32));
  }

  @Test
  void twoAtOnceOneKey() throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    List<Future<SensitiveString>> sealed = new ArrayList<>();
    try (var threads = Executors.newFixedThreadPool(10)) {
      for (int number = 0; number < 10; number++) {
        sealed.add(
            threads.submit(
                () -> {
                  start.await();
                  return sealWith(freshKeys());
                }));
      }
      start.countDown();
    }

    assertThat(keysOf(tenant)).hasSize(4);
    for (Future<SensitiveString> one : sealed) {
      assertThat(open(one.get())).isEqualTo("Quill");
    }
  }

  @Test
  void firstUseBeforeTenantChanged() {
    SensitiveString sealed = seal();
    inTenant(() -> transaction.executeWithoutResult(status -> tenants.ensureTenant(tenant)));

    assertThat(open(sealed)).isEqualTo("Quill");
    assertThat(keysOf(tenant)).hasSize(4);
  }

  @Test
  void theFirstUseMayHappenWhileReading() {
    byte[] found =
        TenantContext.<byte[], RuntimeException>call(
            TenantScope.wholeTenant(tenant),
            () -> {
              TransactionTemplate reading = new TransactionTemplate(transactions);
              reading.setReadOnly(true);
              return reading.execute(status -> index.of("name", "Quill"));
            });

    assertThat(found).hasSize(32);
    assertThat(keysOf(tenant)).hasSize(4);
  }

  @Test
  void aKeyOutlivesTheTransactionThatNeededItFirst() {
    SensitiveString[] sealed = new SensitiveString[1];
    assertThatThrownBy(
            () ->
                inTenant(
                    () ->
                        transaction.executeWithoutResult(
                            status -> {
                              sealed[0] = cipher.seal(WORD, row, "Quill");
                              throw new IllegalStateException("failed on purpose");
                            })))
        .hasMessage("failed on purpose");

    assertThat(openWith(freshKeys(), sealed[0])).isEqualTo("Quill");
  }

  @Test
  void anotherServiceWithItsOwnMemoryLearnsANewVersion() {
    TenantKeys other = freshKeys();
    openWith(other, seal());
    inTenant(() -> keys.replace(KeyPurpose.FIELD));

    SensitiveString fresh = seal();

    assertThat(fresh.sealed()[4]).isEqualTo((byte) 2);
    assertThat(openWith(other, fresh)).isEqualTo("Quill");
  }

  @Test
  void anUnknownVersionIsRefusedAndNothingIsReplaced() {
    byte[] sealed = seal().sealed();
    sealed[4] = 9;

    assertThatThrownBy(() -> open(new SensitiveString(sealed)))
        .isInstanceOf(UnreadableValue.class)
        .hasMessage("there is no field key of version 9");
    assertThat(keysOf(tenant)).hasSize(4);
  }

  @Test
  void twoRotationsAtOnceMakeOneActiveKey() throws Exception {
    seal();
    try (var threads = Executors.newFixedThreadPool(4)) {
      List<? extends Future<?>> all =
          IntStream.range(0, 4)
              .mapToObj(
                  number ->
                      threads.submit(() -> inTenant(() -> freshKeys().replace(KeyPurpose.FIELD))))
              .toList();
      for (Future<?> one : all) {
        one.get();
      }
    }

    assertThat(ask("select count(*) from data_key where purpose = 'field' and state = 'ACTIVE'"))
        .containsExactly("1");
    assertThat(open(seal())).isEqualTo("Quill");
  }

  @Test
  void anotherTenantHasOtherKeys() {
    byte[] own =
        TenantContext.<byte[], RuntimeException>call(scope(), () -> index.of("n", "Quill"));
    byte[] theirs =
        TenantContext.<byte[], RuntimeException>call(
            TenantScope.wholeTenant(UUID.randomUUID()), () -> index.of("n", "Quill"));

    assertThat(own).isNotEqualTo(theirs);
  }

  @Test
  void aKeyMovedToAnotherTenantDoesNotOpen() {
    seal();
    UUID thief = UUID.randomUUID();
    asOwner(
        tenant,
        "alter table data_key no force row level security",
        "insert into data_key (tenant_id, purpose, version, wrapped_key)"
            + " select '"
            + thief
            + "', purpose, version, wrapped_key from data_key where tenant_id = '"
            + tenant
            + "'",
        "alter table data_key force row level security");

    assertThatThrownBy(
            () ->
                TenantContext.run(
                    TenantScope.wholeTenant(thief), () -> cipher.seal(WORD, row, "Quill")))
        .isInstanceOf(UnreadableValue.class);
  }

  private TenantKeys freshKeys() {
    return new TenantKeys("ledger", template, transactions, master, clock);
  }

  private SensitiveString seal() {
    return sealWith(keys);
  }

  private SensitiveString sealWith(TenantKeys known) {
    return TenantContext.<SensitiveString, RuntimeException>call(
        scope(), () -> cipherOf(known).seal(WORD, row, "Quill"));
  }

  private String open(SensitiveString sealed) {
    return openWith(keys, sealed);
  }

  private String openWith(TenantKeys known, SensitiveString sealed) {
    return TenantContext.<String, RuntimeException>call(
        scope(), () -> cipherOf(known).open(WORD, row, sealed));
  }

  private static FieldCipher cipherOf(TenantKeys known) {
    return new FieldCipher(
        "ledger",
        () -> known.active(KeyPurpose.FIELD),
        version -> known.of(KeyPurpose.FIELD, version));
  }

  private List<String> keysOf(UUID owner) {
    return ask("select purpose || ' ' || version from data_key order by purpose, version");
  }

  private List<String> ask(String question) {
    return TenantContext.<List<String>, RuntimeException>call(
        scope(),
        () ->
            transaction.execute(
                status ->
                    database.sql(question).query((line, number) -> line.getString(1)).list()));
  }

  private TenantScope scope() {
    return TenantScope.wholeTenant(tenant);
  }

  private void inTenant(Runnable work) {
    TenantContext.run(scope(), work);
  }
}
