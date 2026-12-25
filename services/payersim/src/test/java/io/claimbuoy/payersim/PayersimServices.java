package io.claimbuoy.payersim;

import static io.claimbuoy.testkit.LocalService.POSTGRES;

import io.claimbuoy.testkit.LocalServices;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;

public final class PayersimServices extends LocalServices {

  static final String KEY = "a-key-for-tests";

  public PayersimServices() {
    super(POSTGRES);
  }

  @Override
  public void initialize(ConfigurableApplicationContext context) {
    super.initialize(context);
    TestPropertyValues.of(
            "CB_SIMULATOR=local",
            "payersim_mailbox_key=" + KEY,
            "claimbuoy.hosts=127.0.0.1,127.0.0.1:22481",
            "claimbuoy.answer-after=1h",
            "claimbuoy.silence=1ms")
        .applyTo(context);
  }
}
