package io.claimbuoy.billing;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.SignedTokens;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

final class Office {

  record Worker(UUID id, UUID subject, String token) {}

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Map<String, Worker> byRole = new HashMap<>();
  final UUID tenant;
  final String name;

  Office(JdbcClient database, PlatformTransactionManager transactions) {
    this.database = database;
    this.transaction = new TransactionTemplate(transactions);
    this.name = "Office " + UUID.randomUUID();
    this.tenant =
        database
            .sql("insert into tenant_registry (name) values (?) returning id")
            .param(name)
            .query(UUID.class)
            .single();
  }

  UUID practice(String code) {
    return inside(
        () ->
            database
                .sql(
                    """
                    insert into practice (tenant_id, code, name, npi, time_zone)
                    values (?, ?, ?, '9000000015', 'America/Chicago') returning id
                    """)
                .params(tenant, code, "Practice " + code)
                .query(UUID.class)
                .single());
  }

  Worker worker(List<String> roles, boolean allPractices, UUID... practices) {
    UUID subject = UUID.randomUUID();
    UUID id =
        inside(
            () ->
                database
                    .sql(
                        """
                        with person as (
                          insert into app_user
                            (tenant_id, subject, username, display_name, email, all_practices)
                          values (:tenant, :subject, :username, 'Test Person',
                                  'person@claimbuoy.example', :all)
                          returning id
                        ), roles as (
                          insert into user_role (user_id, tenant_id, role)
                          select id, :tenant, unnest(:roles) from person
                        ), practices as (
                          insert into user_practice (user_id, tenant_id, practice_id)
                          select id, :tenant, unnest(:practices) from person
                        )
                        select id from person
                        """)
                    .param("tenant", tenant)
                    .param("subject", subject)
                    .param("username", "u" + subject)
                    .param("all", allPractices)
                    .param("roles", roles.toArray(String[]::new))
                    .param("practices", practices)
                    .query(UUID.class)
                    .single());
    return new Worker(
        id, subject, SignedTokens.LOCAL.person(tenant, subject, roles.toArray(String[]::new)));
  }

  Worker with(String role) {
    return byRole.computeIfAbsent(role, wanted -> worker(List.of(wanted), true));
  }

  <T> T inside(Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        TenantScope.wholeTenant(tenant), () -> transaction.execute(status -> work.get()));
  }

  long count(String table) {
    return inside(() -> database.sql("select count(*) from " + table).query(Long.class).single());
  }
}
