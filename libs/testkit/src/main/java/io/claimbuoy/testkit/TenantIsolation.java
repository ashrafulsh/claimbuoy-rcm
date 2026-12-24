package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.tenancy.TenantTables;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
public abstract class TenantIsolation {

  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private TenantTables tables;

  protected abstract UUID tenantWithARowInEveryTable();

  protected abstract UUID anotherTenant();

  @Test
  void everyTableBelongsToATenantOrIsListed() {
    assertThat(tables.unprotected()).isEmpty();
    assertThat(tables.ofTenants()).isNotEmpty();
  }

  @Test
  void anotherTenantCannotReadAnyTable() {
    UUID owner = tenantWithARowInEveryTable();
    UUID stranger = anotherTenant();

    forEveryTable(
        table -> {
          assertThat(count(owner, table, owner)).as("own rows of " + table).isPositive();
          assertThat(count(stranger, table, owner)).as(table).isZero();
        });
  }

  @Test
  void anotherTenantCannotChangeAnyTable() {
    UUID owner = tenantWithARowInEveryTable();
    UUID stranger = anotherTenant();

    forEveryTable(
        table -> {
          long before = count(owner, table, owner);
          if (may(table, "update")) {
            String change = "update " + table + " set tenant_id = tenant_id where tenant_id = ?";
            assertThat(changed(stranger, change, owner)).as(table).isZero();
          }
          if (may(table, "delete")) {
            String removal = "delete from " + table + " where tenant_id = ?";
            assertThat(changed(stranger, removal, owner)).as(table).isZero();
          }
          assertThat(count(owner, table, owner)).as(table).isEqualTo(before);
        });
  }

  @Test
  void anotherTenantCannotWriteARowOfTheOwner() {
    UUID owner = tenantWithARowInEveryTable();
    UUID stranger = anotherTenant();

    forEveryTable(
        table -> {
          if (!may(table, "insert")) {
            return;
          }
          String row =
              as(
                  owner,
                  client ->
                      client
                          .sql(
                              "select to_jsonb(t)::text from "
                                  + table
                                  + " t where tenant_id = ? limit 1")
                          .param(owner)
                          .query(String.class)
                          .single());
          String copy =
              "insert into "
                  + table
                  + " select * from jsonb_populate_record(null::"
                  + table
                  + ", ?::jsonb)";
          assertThatThrownBy(() -> changed(stranger, copy, row))
              .as(table)
              .rootCause()
              .hasMessageContaining("violates row-level security policy");
        });
  }

  @Test
  void withoutATenantNothingIsRead() {
    UUID owner = tenantWithARowInEveryTable();

    forEveryTable(
        table ->
            assertThat(
                    database
                        .sql("select count(*) from " + table + " where tenant_id = ?")
                        .param(owner)
                        .query(Long.class)
                        .single())
                .as(table)
                .isZero());
  }

  @Test
  void theServiceCannotStepAroundThePolicies() {
    assertThat(
            database
                .sql(
                    """
                    select rolbypassrls or rolsuper or rolcreaterole
                        or exists (select from pg_class where relowner = r.oid)
                        or exists (select from pg_auth_members where member = r.oid)
                      from pg_roles r where rolname = current_user
                    """)
                .query(Boolean.class)
                .single())
        .isFalse();
  }

  private void forEveryTable(Consumer<String> check) {
    assertThat(tables.ofTenants()).allSatisfy(check);
  }

  private boolean may(String table, String privilege) {
    return database
        .sql("select has_table_privilege(?, ?)")
        .params(table, privilege)
        .query(Boolean.class)
        .single();
  }

  private long count(UUID reader, String table, UUID owner) {
    return as(
        reader,
        client ->
            client
                .sql("select count(*) from " + table + " where tenant_id = ?")
                .param(owner)
                .query(Long.class)
                .single());
  }

  private int changed(UUID writer, String statement, Object parameter) {
    return as(writer, client -> client.sql(statement).param(parameter).update());
  }

  private <T> T as(UUID tenant, Function<JdbcClient, T> work) {
    return TenantContext.<T, RuntimeException>call(
        TenantScope.wholeTenant(tenant),
        () -> new TransactionTemplate(transactions).execute(status -> work.apply(database)));
  }
}
