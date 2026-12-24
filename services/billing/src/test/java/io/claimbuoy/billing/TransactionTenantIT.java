package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.tenancy.TenantSwitch;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class TransactionTenantIT {

  private static final String COUNT = "select count(*) from practice";

  @Autowired private HikariDataSource pool;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private TenantSwitch tenants;

  private Office office;

  @BeforeEach
  void openAnOfficeWithOnePractice() {
    office = new Office(database, transactions);
    office.practice("QFP");
  }

  @Test
  void settingDoesNotLeakThroughThePool() {
    HikariConfig settings = new HikariConfig();
    settings.setJdbcUrl(pool.getJdbcUrl());
    settings.setUsername(pool.getUsername());
    settings.setPassword(pool.getPassword());
    settings.setMaximumPoolSize(1);
    try (HikariDataSource single = new HikariDataSource(settings)) {
      JdbcClient same = JdbcClient.create(single);
      TransactionTemplate transaction = new TransactionTemplate(new JdbcTransactionManager(single));

      long inside =
          transaction.execute(
              status -> {
                same.sql(
                        """
                        select set_config('app.tenant_id', ?, true),
                               set_config('app.practice_scope', '*', true)
                        """)
                    .param(office.tenant.toString())
                    .query()
                    .singleRow();
                return same.sql(COUNT).query(Long.class).single();
              });

      assertThat(inside).isEqualTo(1);
      assertThat(same.sql(COUNT).query(Long.class).single()).isZero();
    }
  }

  @Test
  void everyConnectionOfThePoolForgetsTheTenant() {
    for (int call = 0; call < 3 * pool.getMaximumPoolSize(); call++) {
      assertThat(office.count("practice")).isEqualTo(1);
      assertThat(database.sql(COUNT).query(Long.class).single()).isZero();
    }
  }

  @Test
  void transactionWithoutATenantIsRefused() {
    assertThatThrownBy(
            () ->
                new TransactionTemplate(transactions)
                    .execute(status -> database.sql(COUNT).query(Long.class).single()))
        .hasMessageContaining("tenant");
  }

  @Test
  void nothingInTheScopeCanWidenIt() {
    TenantScope narrow = new TenantScope(office.tenant, null, false, Set.of());

    long seen =
        TenantContext.<Long, RuntimeException>call(
            narrow,
            () ->
                new TransactionTemplate(transactions)
                    .execute(status -> database.sql(COUNT).query(Long.class).single()));

    assertThat(seen).isZero();
  }

  @Test
  void switchInsideATransactionComesBack() {
    Office other = new Office(database, transactions);

    long[] seen =
        office.inside(
            () ->
                new long[] {
                  tenants.call(
                      TenantScope.wholeTenant(other.tenant),
                      () -> database.sql(COUNT).query(Long.class).single()),
                  database.sql(COUNT).query(Long.class).single()
                });

    assertThat(seen).containsExactly(0, 1);
  }
}
