package io.claimbuoy.payersim;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

class StartIT {

  @Test
  void refusesToStartWithoutTheSwitch() {
    SpringApplicationBuilder simulator =
        new SpringApplicationBuilder(PayersimApplication.class)
            .initializers(new PayersimServices());

    assertThatThrownBy(() -> simulator.run("--server.port=0", "--claimbuoy.simulator=off"))
        .rootCause()
        .hasMessageContaining("CB_SIMULATOR=local");
  }
}
