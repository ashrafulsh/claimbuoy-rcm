package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.platform.tenancy.TenantTables;
import io.claimbuoy.testkit.TenantIsolation;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@ContextConfiguration(initializers = BillingServices.class)
class TenantIsolationIT extends TenantIsolation {

  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private TenantTables tables;

  @Value("${spring.flyway.url}")
  private String address;

  @Value("${postgres_billing_owner}")
  private String ownerPassword;

  private Office owner;
  private Office stranger;

  @BeforeEach
  void openTwoOffices() {
    owner = new Office(database, transactions);
    stranger = new Office(database, transactions);
    owner.worker(List.of("BILLER"), false, owner.practice("QFP"));
    owner.inside(
        () ->
            database
                .sql(
                    """
                    insert into idempotency_key
                      (tenant_id, user_id, key, request_hash, response_code, response_headers,
                       response_body, expires_at)
                    values (?, ?, 'one', '\\x00', 201, '{}', '{}', now() + interval '1 day')
                    """)
                .params(owner.tenant, UUID.randomUUID())
                .update());
  }

  @Override
  protected UUID tenantWithARowInEveryTable() {
    return owner.tenant;
  }

  @Override
  protected UUID anotherTenant() {
    return stranger.tenant;
  }

  @Test
  void tableWithoutAPolicyIsNamed() {
    JdbcClient builder =
        JdbcClient.create(new DriverManagerDataSource(address, "billing_owner", ownerPassword));
    try {
      builder.sql("create table left_open (id int, tenant_id uuid not null)").update();
      builder
          .sql(
              """
              create table half_open (id int, tenant_id uuid not null, practice_id uuid not null)
              """)
          .update();
      builder.sql("select platform.enable_tenant_rls('half_open', false)").query().singleValue();

      builder.sql("create table open_to_us (id int, tenant_id uuid not null)").update();
      builder.sql("select platform.enable_tenant_rls('open_to_us', false)").query().singleValue();
      builder.sql("create policy wide on open_to_us to billing_app using (true)").update();

      assertThat(tables.unprotected()).containsExactly("half_open", "left_open", "open_to_us");
    } finally {
      builder.sql("drop table if exists left_open, half_open, open_to_us").update();
    }
  }
}
