package io.claimbuoy.ledger;

import io.claimbuoy.testkit.OpenApiContract;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LedgerServices.class)
class OpenApiIT extends OpenApiContract {

  @Test
  void answersToAFinanceManagerFollowTheContract() {
    answersFollowTheContractFor("FINANCE_MANAGER");
  }
}
