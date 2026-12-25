package io.claimbuoy.platform.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;

public final class HashChain {

  private static final int HASH_BYTES = 32;

  private HashChain() {}

  public static byte[] start() {
    return new byte[HASH_BYTES];
  }

  public static byte[] next(byte[] previous, Map<String, ?> entry) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(previous);
      return digest.digest(CanonicalJson.of(entry).getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }
}
