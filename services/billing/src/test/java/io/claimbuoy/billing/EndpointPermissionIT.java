package io.claimbuoy.billing;

import io.claimbuoy.testkit.EndpointRefusals;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@ContextConfiguration(initializers = BillingServices.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EndpointPermissionIT extends EndpointRefusals {

  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Office office;

  @BeforeEach
  void openAnOffice() {
    if (office == null) {
      office = new Office(database, transactions);
    }
  }

  @Override
  protected UUID tenant() {
    return office.tenant;
  }

  @Override
  protected String tokenOf(String role) {
    return office.with(role).token();
  }
}
