package io.claimbuoy.platform.crypto;

import io.claimbuoy.platform.messaging.MessagingTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;

@DirtiesContext
@ContextConfiguration(
    initializers = MasterKeyMissingIT.WithoutAKey.class,
    inheritInitializers = false)
class MasterKeyMissingIT extends MessagingTest {

  static final class WithoutAKey
      implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext context) {
      new Services().initialize(context);
      TestPropertyValues.of("master_key_ledger=").applyTo(context);
    }
  }

  @Autowired private RestTestClient http;

  @Test
  void theServiceLivesButIsNotReady() {
    http.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
    http.get().uri("/actuator/health/readiness").exchange().expectStatus().isEqualTo(503);
  }
}
