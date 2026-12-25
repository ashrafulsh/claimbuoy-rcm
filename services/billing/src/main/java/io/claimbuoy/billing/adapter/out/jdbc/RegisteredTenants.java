package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.platform.tenancy.TenantWalk;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class RegisteredTenants implements TenantWalk.ActiveTenants {

  private final JdbcClient database;

  RegisteredTenants(JdbcClient database) {
    this.database = database;
  }

  @Override
  public List<UUID> ids() {
    return database
        .sql("select id from tenant_registry where status = 'ACTIVE' order by id")
        .query(UUID.class)
        .list();
  }
}
