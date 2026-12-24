package io.claimbuoy.platform.messaging;

public final class MessageRefused extends RuntimeException {

  public MessageRefused(String reason) {
    super(reason);
  }
}
