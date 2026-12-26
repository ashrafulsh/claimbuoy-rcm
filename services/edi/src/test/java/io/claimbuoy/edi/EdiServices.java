package io.claimbuoy.edi;

import static io.claimbuoy.testkit.LocalService.KAFKA;
import static io.claimbuoy.testkit.LocalService.POSTGRES;
import static io.claimbuoy.testkit.LocalService.RABBIT;

import io.claimbuoy.testkit.LocalServices;
import io.claimbuoy.testkit.SignedTokens;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;

public final class EdiServices extends LocalServices {

  public EdiServices() {
    super(POSTGRES, KAFKA, RABBIT);
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    super.initialize(context);
    TestPropertyValues.of(SignedTokens.LOCAL.grantsSettings())
        .and(
            "PARTNER_ORIGINS=" + StubPartner.LOCAL.origin(),
            "claimbuoy.partner-patience=PT1S",
            "claimbuoy.live-patience=PT1S",
            "claimbuoy.partner-round.first=PT1H",
            "claimbuoy.batch-watch.first=PT1H")
        .applyTo(context);
  }
}
