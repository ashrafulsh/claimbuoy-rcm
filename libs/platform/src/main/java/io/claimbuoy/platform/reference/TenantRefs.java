package io.claimbuoy.platform.reference;

import io.claimbuoy.platform.tenancy.TenantWalk;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public class TenantRefs implements TenantWalk.ActiveTenants {

  private final JdbcClient database;

  TenantRefs(JdbcClient database) {
    this.database = database;
  }

  public void ensureTenant(UUID tenant) {
    database
        .sql("insert into tenant_ref (tenant_id) values (?) on conflict do nothing")
        .param(tenant)
        .update();
  }

  void change(UUID tenant, String status, int version) {
    database
        .sql("update tenant_ref set status = ?, version = ? where tenant_id = ? and version < ?")
        .params(status, version, tenant, version)
        .update();
  }

  @Override
  public List<UUID> ids() {
    return database
        .sql("select tenant_id from tenant_ref where status = 'ACTIVE' order by tenant_id")
        .query(UUID.class)
        .list();
  }
}
