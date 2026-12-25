package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.TenantStore;
import io.claimbuoy.billing.domain.Tenant;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcTenantStore implements TenantStore {

  private final JdbcClient database;

  JdbcTenantStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public Tenant add(String name) {
    try {
      return database
          .sql(
              """
              insert into tenant_registry (name, created_by) values (:name, :actor)
              returning id, name, status
              """)
          .param("name", name)
          .param("actor", TenantContext.require().actor())
          .query(Tenant.class)
          .single();
    } catch (DuplicateKeyException taken) {
      throw Problems.faults(
          "name-taken",
          "Another tenant has this name.",
          List.of(new Problems.Fault("#/name", "Another tenant has this name.")));
    }
  }

  @Override
  public Tenant get(UUID id) {
    return database
        .sql("select id, name, status from tenant_registry where id = :id")
        .param("id", id)
        .query(Tenant.class)
        .single();
  }

  @Override
  public boolean isDemo() {
    return database
        .sql("select demo from tenant_registry where id = :id")
        .param("id", TenantContext.require().tenant())
        .query(Boolean.class)
        .single();
  }

  @Override
  public List<Tenant> after(String name, int most) {
    return database
        .sql(
            """
            select id, name, status from tenant_registry
             where name > :after order by name limit :most
            """)
        .param("after", name)
        .param("most", most)
        .query(Tenant.class)
        .list();
  }
}
