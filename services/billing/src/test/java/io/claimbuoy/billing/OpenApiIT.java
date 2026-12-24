package io.claimbuoy.billing;

import io.claimbuoy.testkit.OpenApiContract;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@ContextConfiguration(initializers = BillingServices.class)
class OpenApiIT extends OpenApiContract {

  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  @Override
  protected String tokenOf(String role) {
    return new Office(database, transactions).with(role).token();
  }
}
