package io.claimbuoy.platform.crypto;

public interface MasterKey {

  byte[] wrap(byte[] key, String place);

  byte[] unwrap(byte[] wrapped, String place);
}
