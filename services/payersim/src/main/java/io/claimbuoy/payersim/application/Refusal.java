package io.claimbuoy.payersim.application;

public final class Refusal extends RuntimeException {

  private final int status;
  private final String type;

  public Refusal(int status, String type, String detail) {
    super(detail);
    this.status = status;
    this.type = type;
  }

  public int status() {
    return status;
  }

  public String type() {
    return type;
  }
}
