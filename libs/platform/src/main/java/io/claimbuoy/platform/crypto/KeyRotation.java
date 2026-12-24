package io.claimbuoy.platform.crypto;

import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class KeyRotation {

  static final int SLICE = 500;

  private static final Duration EVERY_WRITER_KNOWS = TenantKeys.KEPT.multipliedBy(2);
  private static final UUID BEFORE_ALL = new UUID(0, 0);

  private record Retired(UUID id, int version) {}

  private record Row(UUID id, SensitiveString value) {}

  private final JdbcTemplate database;
  private final TransactionTemplate transaction;
  private final TenantKeys keys;
  private final FieldCipher cipher;
  private final List<SealedColumn> columns;
  private final Audit audit;
  private final Clock clock;
  private final Map<UUID, Long> pending = new ConcurrentHashMap<>();

  KeyRotation(
      JdbcTemplate database,
      PlatformTransactionManager transactions,
      TenantKeys keys,
      FieldCipher cipher,
      List<SealedColumn> columns,
      Audit audit,
      Clock clock) {
    this.database = database;
    this.transaction = new TransactionTemplate(transactions);
    this.keys = keys;
    this.cipher = cipher;
    this.columns = columns;
    this.audit = audit;
    this.clock = clock;
  }

  void begin() {
    keys.replace(KeyPurpose.FIELD);
  }

  void work() {
    UUID tenant = TenantContext.require().tenant();
    DataKey active = keys.reloaded(KeyPurpose.FIELD);
    if (!isRunning(tenant)) {
      pending.remove(tenant);
      return;
    }
    pending.put(tenant, left(tenant, active));
    columns.forEach(column -> rewrite(tenant, column, active));
    long left = left(tenant, active);
    pending.put(tenant, left);
    if (left == 0) {
      retire(tenant);
    }
  }

  double pending() {
    return pending.values().stream().mapToLong(Long::longValue).sum();
  }

  private boolean isRunning(UUID tenant) {
    return Boolean.TRUE.equals(
        transaction.execute(
            status ->
                database.queryForObject(
                    """
                    select exists (select from data_key
                                    where tenant_id = ? and purpose = 'field'
                                      and state = 'RETIRING')
                    """,
                    Boolean.class,
                    tenant)));
  }

  private void rewrite(UUID tenant, SealedColumn column, DataKey active) {
    UUID last = BEFORE_ALL;
    while (last != null) {
      UUID from = last;
      last = transaction.execute(status -> slice(tenant, column, active, from));
    }
  }

  private UUID slice(UUID tenant, SealedColumn column, DataKey active, UUID from) {
    List<Row> old =
        database.query(
            """
            select %2$s, %3$s from %1$s
             where tenant_id = ? and %2$s > ? and substring(%3$s from 2 for 4) <> ?
             order by %2$s limit ? for update skip locked
            """
                .formatted(column.table(), column.key(), column.column()),
            (row, number) ->
                new Row(row.getObject(1, UUID.class), new SensitiveString(row.getBytes(2))),
            tenant,
            from,
            version(active),
            SLICE);
    if (old.isEmpty()) {
      return null;
    }
    UUID[] ids = old.stream().map(Row::id).toArray(UUID[]::new);
    byte[][] sealed =
        old.stream()
            .map(row -> cipher.seal(column, row.id(), cipher.open(column, row.id(), row.value())))
            .map(SensitiveString::sealed)
            .toArray(byte[][]::new);
    database.update(
        """
        update %1$s set %3$s = fresh.sealed
          from unnest(?::uuid[], ?::bytea[]) as fresh(id, sealed)
         where %1$s.tenant_id = ? and %1$s.%2$s = fresh.id
        """
            .formatted(column.table(), column.key(), column.column()),
        ids,
        sealed,
        tenant);
    return old.getLast().id();
  }

  private long left(UUID tenant, DataKey active) {
    return columns.stream().mapToLong(column -> left(tenant, column, active)).sum();
  }

  private long left(UUID tenant, SealedColumn column, DataKey active) {
    return transaction.execute(
        status ->
            database.queryForObject(
                "select count(*) from %s where tenant_id = ? and substring(%s from 2 for 4) <> ?"
                    .formatted(column.table(), column.column()),
                Long.class,
                tenant,
                version(active)));
  }

  private void retire(UUID tenant) {
    transaction.executeWithoutResult(
        status ->
            database
                .query(
                    """
                update data_key set state = 'RETIRED'
                 where tenant_id = ? and purpose = 'field' and state = 'RETIRING'
                   and exists (select from data_key as newer
                                where newer.tenant_id = data_key.tenant_id
                                  and newer.purpose = 'field' and newer.state = 'ACTIVE'
                                  and newer.created_at < ?)
                returning id, version
                """,
                    (row, number) -> new Retired(row.getObject(1, UUID.class), row.getInt(2)),
                    tenant,
                    Timestamp.from(clock.instant().minus(EVERY_WRITER_KNOWS)))
                .forEach(
                    key ->
                        audit.record(
                            AuditAction.KEY_ROTATED,
                            AuditSubject.DATA_KEY,
                            key.id(),
                            note ->
                                note.with(AuditField.PURPOSE, KeyPurpose.FIELD)
                                    .with(AuditField.VERSION, key.version()))));
  }

  private static byte[] version(DataKey key) {
    return ByteBuffer.allocate(Integer.BYTES).putInt(key.version()).array();
  }
}
