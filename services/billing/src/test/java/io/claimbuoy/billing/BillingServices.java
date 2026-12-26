package io.claimbuoy.billing;

import static io.claimbuoy.testkit.LocalService.IDENTITY;
import static io.claimbuoy.testkit.LocalService.KAFKA;
import static io.claimbuoy.testkit.LocalService.POSTGRES;
import static io.claimbuoy.testkit.LocalService.RABBIT;
import static io.claimbuoy.testkit.LocalService.REDIS;

import io.claimbuoy.testkit.LocalServices;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;

public final class BillingServices extends LocalServices {

  public BillingServices() {
    super(POSTGRES, KAFKA, RABBIT, REDIS, IDENTITY);
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    super.initialize(context);
    TestPropertyValues.of(
            "claimbuoy.exchange=" + StubExchange.LOCAL.address(),
            "claimbuoy.journal=" + StubExchange.LOCAL.address(),
            "claimbuoy.live-patience=PT1S",
            "claimbuoy.follow-up.first=PT24H")
        .applyTo(context);
  }
}
