package io.claimbuoy.ledger;

import static io.claimbuoy.testkit.LocalService.KAFKA;
import static io.claimbuoy.testkit.LocalService.POSTGRES;
import static io.claimbuoy.testkit.LocalService.RABBIT;

import io.claimbuoy.testkit.LocalServices;
import io.claimbuoy.testkit.SignedTokens;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;

public final class LedgerServices extends LocalServices {

  public LedgerServices() {
    super(POSTGRES, KAFKA, RABBIT);
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    super.initialize(context);
    TestPropertyValues.of(SignedTokens.LOCAL.grantsSettings())
        .and(
            "claimbuoy.ledger-check=-",
            "claimbuoy.posting-watch=-",
            "claimbuoy.posting-retry=-",
            "claimbuoy.deposit-matching=-")
        .applyTo(context);
  }
}
