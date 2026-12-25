package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.platform.crypto.FieldCipher;
import io.claimbuoy.platform.crypto.SealedColumn;
import io.claimbuoy.platform.crypto.SensitiveString;
import io.claimbuoy.platform.crypto.UnreadableValue;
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
  @Autowired private FieldCipher cipher;

  protected UUID tenantWithARowInEveryTable() {
    return withMessages(UUID.randomUUID());
  }

  protected UUID anotherTenant() {
    return UUID.randomUUID();
  }

  protected final UUID withMessages(UUID tenant) {
    return as(
        tenant,
        client -> {
          client
              .sql(
                  """
                  insert into outbox
                    (id, tenant_id, channel, destination, msg_key, type, payload, created_at, sent_at)
                  values (gen_random_uuid(), ?, 'KAFKA', 'nowhere', 'nothing', 'Nothing', '{}',
                          now(), now())
                  """)
              .param(tenant)
              .update();
          client
              .sql(
                  """
                  insert into inbox (consumer, event_id, tenant_id, source, received_at)
                  values ('nobody', gen_random_uuid(), ?, 'nowhere', now())
                  """)
              .param(tenant)
              .update();
          client
              .sql(
                  """
                  insert into idempotency_key
                    (tenant_id, user_id, key, request_hash, response_code, response_headers,
                     response_body, expires_at)
                  values (?, gen_random_uuid(), gen_random_uuid()::text, '\\x00', 201, '{}', '{}',
                          now() + interval '1 day')
                  """)
              .param(tenant)
              .update();
          client
              .sql(
                  """
                  with chain as (insert into audit_chain_head (tenant_id) values (:tenant)),
                       key as (
                         insert into data_key (tenant_id, purpose, version, wrapped_key)
                         values (:tenant, 'field', 1, '\\x00'))
                  insert into audit_log
                    (tenant_id, seq, id, at, actor_kind, action, entity_type, outcome, detail,
                     prev_hash, hash)
                  values (:tenant, 1, gen_random_uuid(), now(), 'SYSTEM', 'NOTHING', 'NOBODY', 'OK',
                          '{}', sha256(''), sha256(''))
                  """)
              .param("tenant", tenant)
              .update();
          if (tables.ofTenants().contains("practice_ref")) {
            client
                .sql(
                    """
                    insert into practice_ref
                      (practice_id, tenant_id, code, name, npi, time_zone, version)
                    values (gen_random_uuid(), ?, 'QFP', 'Quill Family Practice', '9000000015',
                            'America/Chicago', 0)
                    """)
                .param(tenant)
                .update();
          }
          if (tables.ofTenants().contains("payer_ref")) {
            client
                .sql(
                    """
                    with payer as (
                      insert into payer_ref
                        (payer_id, tenant_id, electronic_id, name, kind, version)
                      values (gen_random_uuid(), :tenant, 'ZZPAY01', 'Demo Health', 'COMMERCIAL', 0)
                      returning payer_id)
                    insert into payer_rule_ref
                      (id, tenant_id, payer_id, effective, omits_pr_in_reversal)
                    select gen_random_uuid(), :tenant, payer_id, '[2026-01-01,)', false from payer
                    """)
                .param("tenant", tenant)
                .update();
          }
          if (tables.ofTenants().contains("role_map_ref")) {
            client
                .sql(
                    """
                    insert into role_map_ref
                      (id, tenant_id, group_code, reason_code, role, version)
                    values (gen_random_uuid(), ?, 'PROVIDER', 'ZZ001', 'CONTRACTUAL', 0)
                    """)
                .param(tenant)
                .update();
          }
          if (tables.ofTenants().contains("patient_account")) {
            client
                .sql(
                    """
                    insert into patient_account
                      (tenant_id, practice_id, patient_id, number, status, version)
                    values (?, gen_random_uuid(), gen_random_uuid(), 'P00000001', 'ACTIVE', 0)
                    """)
                .param(tenant)
                .update();
          }
          if (tables.ofTenants().contains("audit_copy")) {
            client
                .sql(
                    """
                    insert into audit_copy
                      (tenant_id, service, seq, at, action, entity_type, outcome, hash)
                    values (?, 'billing', 1, now(), 'NOTHING', 'NOBODY', 'OK', sha256(''))
                    """)
                .param(tenant)
                .update();
          }
          return tenant;
        });
  }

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
          String columns = storedColumns(table);
          String copy =
              "insert into %s (%s) select %s from jsonb_populate_record(null::%s, ?::jsonb)"
                  .formatted(table, columns, columns, table);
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
  void aNewTenantCanSealAValueInThisService() {
    SealedColumn column = new SealedColumn("nowhere", "nothing");
    UUID tenant = UUID.randomUUID();
    UUID row = UUID.randomUUID();

    SensitiveString sealed = as(tenant, client -> cipher.seal(column, row, "Quill"));

    String opened = as(tenant, client -> cipher.open(column, row, sealed));
    assertThat(opened).isEqualTo("Quill");
    assertThatThrownBy(() -> as(UUID.randomUUID(), client -> cipher.open(column, row, sealed)))
        .isInstanceOf(UnreadableValue.class);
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

  private String storedColumns(String table) {
    return database
        .sql(
            """
            select string_agg(quote_ident(attname), ', ' order by attnum) from pg_attribute
             where attrelid = ?::regclass and attnum > 0 and not attisdropped
               and attgenerated = ''
            """)
        .param(table)
        .query(String.class)
        .single();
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
