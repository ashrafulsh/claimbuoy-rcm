package io.claimbuoy.platform.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.function.IntFunction;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Envelope {

  private static final byte FORMAT = 1;
  private static final int NONCE_BYTES = 12;
  private static final int TAG_BYTES = 16;
  private static final int HEAD_BYTES = 1 + Integer.BYTES + NONCE_BYTES;
  private static final SecureRandom RANDOM = new SecureRandom();

  private Envelope() {}

  static byte[] seal(DataKey key, String place, byte[] clear) {
    byte[] nonce = new byte[NONCE_BYTES];
    RANDOM.nextBytes(nonce);
    try {
      byte[] hidden = cipher(Cipher.ENCRYPT_MODE, key.secret(), nonce, place).doFinal(clear);
      return ByteBuffer.allocate(HEAD_BYTES + hidden.length)
          .put(FORMAT)
          .putInt(key.version())
          .put(nonce)
          .put(hidden)
          .array();
    } catch (GeneralSecurityException impossible) {
      throw new IllegalStateException("this machine cannot encrypt", impossible);
    }
  }

  static byte[] open(IntFunction<DataKey> keys, String place, byte[] sealed) {
    if (sealed.length < HEAD_BYTES + TAG_BYTES || sealed[0] != FORMAT) {
      throw new UnreadableValue("the stored value is not a sealed one");
    }
    ByteBuffer parts = ByteBuffer.wrap(sealed).position(1);
    DataKey key = keys.apply(parts.getInt());
    byte[] nonce = new byte[NONCE_BYTES];
    parts.get(nonce);
    try {
      return cipher(Cipher.DECRYPT_MODE, key.secret(), nonce, place)
          .doFinal(sealed, parts.position(), parts.remaining());
    } catch (GeneralSecurityException changedOrMoved) {
      throw new UnreadableValue("the stored value was changed or belongs elsewhere");
    }
  }

  private static Cipher cipher(int mode, SecretKey key, byte[] nonce, String place)
      throws GeneralSecurityException {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, key, new GCMParameterSpec(TAG_BYTES * Byte.SIZE, nonce));
    cipher.updateAAD(place.getBytes(StandardCharsets.UTF_8));
    return cipher;
  }
}
