package io.claimbuoy.platform.crypto;

import javax.crypto.SecretKey;

record DataKey(int version, SecretKey secret) {

  @Override
  public String toString() {
    return "[key " + version + "]";
  }
}
