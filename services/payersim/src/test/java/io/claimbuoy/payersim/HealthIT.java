package io.claimbuoy.payersim;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.testkit.HealthContract;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.util.ClassUtils;

@ContextConfiguration(initializers = PayersimServices.class)
class HealthIT extends HealthContract {

  @Test
  @Override
  protected void tracesLeaveWithoutPersonalData() {
    assertThat(ClassUtils.isPresent("io.opentelemetry.sdk.trace.SpanProcessor", null)).isFalse();
  }
}
