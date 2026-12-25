package io.claimbuoy.payersim.application;

import java.time.Duration;

public record Silence(Duration length) {

  public Refusal keep() {
    try {
      Thread.sleep(length);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
    return new Refusal(504, "payer-silent", "The payer did not answer.");
  }
}
