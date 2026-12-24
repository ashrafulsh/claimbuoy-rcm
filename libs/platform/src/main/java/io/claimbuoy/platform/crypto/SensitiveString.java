package io.claimbuoy.platform.crypto;

import java.util.Arrays;

public final class SensitiveString {

  private final byte[] sealed;

  SensitiveString(byte[] sealed) {
    this.sealed = sealed.clone();
  }

  byte[] sealed() {
    return sealed.clone();
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof SensitiveString same && Arrays.equals(sealed, same.sealed);
  }

  @Override
  public int hashCode() {
    return Arrays.hashCode(sealed);
  }

  @Override
  public String toString() {
    return "[sealed]";
  }
}
