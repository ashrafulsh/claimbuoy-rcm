package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.ReasonRole;
import io.claimbuoy.ledger.application.ReasonRoleStore;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class JdbcReasonRoleStore implements ReasonRoleStore {

  private final JdbcTemplate database;

  JdbcReasonRoleStore(JdbcTemplate database) {
    this.database = database;
  }

  @Override
  public void keepNewest(List<ReasonRole> roles) {
    UUID tenant = TenantContext.require().tenant();
    database.batchUpdate(
        """
        insert into role_map_ref
          (id, tenant_id, payer_id, group_code, reason_code, role, version)
        values (?, ?, ?, ?, ?, ?, ?)
        on conflict (id) do update set role = excluded.role, version = excluded.version
        where role_map_ref.version < excluded.version
        """,
        roles.stream()
            .map(
                role ->
                    new Object[] {
                      role.mappingId(),
                      tenant,
                      role.payerId(),
                      role.group(),
                      role.reasonCode(),
                      role.role(),
                      role.version()
                    })
            .toList());
  }
}
