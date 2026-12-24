package io.claimbuoy.insight.adapter.out.jdbc;

import io.claimbuoy.insight.application.AuditCopy;
import io.claimbuoy.insight.application.AuditCopyStore;
import io.claimbuoy.platform.audit.AuditVerifier.Anchor;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JdbcAuditCopyStore implements AuditCopyStore {

  private final JdbcTemplate database;

  JdbcAuditCopyStore(JdbcTemplate database) {
    this.database = database;
  }

  @Override
  public void add(List<AuditCopy> entries) {
    UUID tenant = TenantContext.require().tenant();
    database.batchUpdate(
        """
        insert into audit_copy
          (tenant_id, service, seq, at, actor_id, action, entity_type, entity_id, practice_id,
           outcome, hash)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        on conflict do nothing
        """,
        entries.stream()
            .map(
                entry ->
                    new Object[] {
                      tenant,
                      entry.service(),
                      entry.seq(),
                      Timestamp.from(entry.at()),
                      entry.actorId(),
                      entry.action(),
                      entry.entityType(),
                      entry.entityId(),
                      entry.practiceId(),
                      entry.outcome(),
                      HexFormat.of().parseHex(entry.hash())
                    })
            .toList());
  }

  @Override
  @Transactional(readOnly = true)
  public List<Anchor> lastOfEachService() {
    UUID tenant = TenantContext.require().tenant();
    return database.query(
        """
        select distinct on (service) service, seq, encode(hash, 'hex')
          from audit_copy where tenant_id = ? order by service, seq desc
        """,
        (row, number) -> new Anchor(row.getString(1), tenant, row.getLong(2), row.getString(3)),
        tenant);
  }
}
