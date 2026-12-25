package io.claimbuoy.platform.crypto;

import static java.util.stream.Collectors.toMap;

import io.claimbuoy.platform.tenancy.TenantContext;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

public final class TenantKeys {

  static final Duration KEPT = Duration.ofMinutes(10);

  private static final int KEY_BYTES = 32;

  private record Id(KeyPurpose purpose, int version) {}

  private record Stored(Id id, byte[] wrapped, boolean active) {}

  private record Ring(Instant until, Map<Id, DataKey> all, Map<KeyPurpose, DataKey> active) {}

  private final String service;
  private final JdbcTemplate database;
  private final TransactionTemplate joined;
  private final TransactionTemplate alone;
  private final MasterKey master;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();
  private final Map<UUID, Ring> known = new ConcurrentHashMap<>();

  TenantKeys(
      String service,
      JdbcTemplate database,
      PlatformTransactionManager transactions,
      MasterKey master,
      Clock clock) {
    this.service = service;
    this.database = database;
    this.joined = new TransactionTemplate(transactions);
    this.alone = new TransactionTemplate(transactions);
    this.alone.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.master = master;
    this.clock = clock;
  }

  public void ensure() {
    ring();
  }

  DataKey active(KeyPurpose purpose) {
    return ring().active().get(purpose);
  }

  DataKey of(KeyPurpose purpose, int version) {
    return find(purpose, version)
        .orElseThrow(
            () ->
                new UnreadableValue(
                    "there is no " + purpose.column() + " key of version " + version));
  }

  Optional<DataKey> find(KeyPurpose purpose, int version) {
    Id id = new Id(purpose, version);
    DataKey key = ring().all().get(id);
    return Optional.ofNullable(
        key == null ? load(TenantContext.require().tenant()).all().get(id) : key);
  }

  void replace(KeyPurpose purpose) {
    UUID tenant = TenantContext.require().tenant();
    alone.executeWithoutResult(
        status ->
            database.update(
                """
                update data_key set state = 'RETIRING'
                 where tenant_id = ? and purpose = ? and state = 'ACTIVE'
                """,
                tenant,
                purpose.column()));
    load(tenant);
  }

  DataKey reloaded(KeyPurpose purpose) {
    return load(TenantContext.require().tenant()).active().get(purpose);
  }

  private Ring ring() {
    UUID tenant = TenantContext.require().tenant();
    Ring ring = known.get(tenant);
    return ring == null || !clock.instant().isBefore(ring.until()) ? load(tenant) : ring;
  }

  private Ring load(UUID tenant) {
    List<Stored> stored = joined.execute(status -> read(tenant));
    if (lacking(stored).length > 0) {
      stored = alone.execute(status -> complete(tenant));
    }
    Map<Id, DataKey> all = stored.stream().collect(toMap(Stored::id, key -> opened(tenant, key)));
    Map<KeyPurpose, DataKey> active = new EnumMap<>(KeyPurpose.class);
    stored.stream()
        .filter(Stored::active)
        .forEach(key -> active.put(key.id().purpose(), all.get(key.id())));
    Instant now = clock.instant();
    known.values().removeIf(old -> !now.isBefore(old.until()));
    Ring ring = new Ring(now.plus(KEPT), all, active);
    known.put(tenant, ring);
    return ring;
  }

  private List<Stored> read(UUID tenant) {
    return database.query(
        """
        select purpose, version, wrapped_key, state from data_key
         where tenant_id = ? order by purpose, version desc limit 1000
        """,
        (row, number) ->
            new Stored(
                new Id(KeyPurpose.of(row.getString(1)), row.getInt(2)),
                row.getBytes(3),
                row.getString(4).equals("ACTIVE")),
        tenant);
  }

  private List<Stored> complete(UUID tenant) {
    List<Stored> stored = read(tenant);
    List<Object[]> rows =
        Arrays.stream(lacking(stored))
            .map(purpose -> new Id(purpose, newest(stored, purpose) + 1))
            .map(
                id ->
                    new Object[] {tenant, id.purpose().column(), id.version(), wrapped(tenant, id)})
            .toList();
    database.batchUpdate(
        """
        insert into data_key (tenant_id, purpose, version, wrapped_key) values (?, ?, ?, ?)
        on conflict do nothing
        """,
        rows);
    return read(tenant);
  }

  private static KeyPurpose[] lacking(List<Stored> stored) {
    return Arrays.stream(KeyPurpose.values())
        .filter(
            purpose ->
                stored.stream().noneMatch(key -> key.active() && key.id().purpose() == purpose))
        .toArray(KeyPurpose[]::new);
  }

  private static int newest(List<Stored> stored, KeyPurpose purpose) {
    return stored.stream()
        .filter(key -> key.id().purpose() == purpose)
        .mapToInt(key -> key.id().version())
        .max()
        .orElse(0);
  }

  private byte[] wrapped(UUID tenant, Id id) {
    byte[] key = new byte[KEY_BYTES];
    random.nextBytes(key);
    return master.wrap(key, place(tenant, id));
  }

  private DataKey opened(UUID tenant, Stored key) {
    byte[] secret = master.unwrap(key.wrapped(), place(tenant, key.id()));
    return new DataKey(key.id().version(), new SecretKeySpec(secret, "AES"));
  }

  private String place(UUID tenant, Id id) {
    return String.join(
        "|", service, "data_key", id.purpose().column() + " " + id.version(), tenant.toString());
  }
}
