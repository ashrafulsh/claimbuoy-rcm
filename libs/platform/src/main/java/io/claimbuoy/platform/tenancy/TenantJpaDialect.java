package io.claimbuoy.platform.tenancy;

import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import org.hibernate.Session;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;

final class TenantJpaDialect extends HibernateJpaDialect {

  static final String SETTINGS =
      "select set_config('app.tenant_id', ?, true), set_config('app.practice_scope', ?, true)";

  @Override
  public Object beginTransaction(EntityManager entities, TransactionDefinition definition)
      throws SQLException {
    TenantScope scope =
        TenantContext.current()
            .orElseThrow(
                () -> new IllegalTransactionStateException("a transaction needs a tenant"));
    Object begun = super.beginTransaction(entities, definition);
    entities
        .unwrap(Session.class)
        .doWork(
            connection -> {
              try (var settings = connection.prepareStatement(SETTINGS)) {
                settings.setString(1, scope.tenant().toString());
                settings.setString(2, scope.practiceSetting());
                settings.execute();
              }
            });
    return begun;
  }
}
