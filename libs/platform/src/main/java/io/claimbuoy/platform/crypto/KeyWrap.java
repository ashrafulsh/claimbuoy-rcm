package io.claimbuoy.platform.crypto;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

final class KeyWrap {

  private static final int SHORTEST_BITS = 3072;

  private KeyWrap() {}

  static PublicKey publicKey(String file, String content) {
    return read(file, () -> factory().generatePublic(new X509EncodedKeySpec(decoded(content))));
  }

  static PrivateKey privateKey(String file, String content) {
    return read(file, () -> factory().generatePrivate(new PKCS8EncodedKeySpec(decoded(content))));
  }

  static byte[] wrap(PublicKey reader, UUID tenant, DataKey key) {
    try {
      return cipher(Cipher.ENCRYPT_MODE, reader, tenant, key.version())
          .doFinal(key.secret().getEncoded());
    } catch (GeneralSecurityException impossible) {
      throw new IllegalStateException("this machine cannot wrap a key", impossible);
    }
  }

  static byte[] unwrap(PrivateKey own, UUID tenant, int version, byte[] wrapped) {
    try {
      return cipher(Cipher.DECRYPT_MODE, own, tenant, version).doFinal(wrapped);
    } catch (GeneralSecurityException notOurs) {
      throw new UnreadableValue("the transit key " + version + " was wrapped for somebody else");
    }
  }

  private static Cipher cipher(int mode, Key key, UUID tenant, int version)
      throws GeneralSecurityException {
    byte[] label = ("transit|" + tenant + "|" + version).getBytes(UTF_8);
    Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
    cipher.init(
        mode,
        key,
        new OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, new PSource.PSpecified(label)));
    return cipher;
  }

  private interface Reading<T> {
    T read() throws GeneralSecurityException;
  }

  private static <T extends Key> T read(String file, Reading<T> reading) {
    try {
      T key = reading.read();
      if (((RSAKey) key).getModulus().bitLength() >= SHORTEST_BITS) {
        return key;
      }
    } catch (GeneralSecurityException | IllegalArgumentException unreadable) {
      throw new IllegalStateException(wanted(file));
    }
    throw new IllegalStateException(wanted(file));
  }

  private static String wanted(String file) {
    return "The secret file "
        + file
        + " holds no RSA key of 3072 bits. Run scripts/secrets.sh init.";
  }

  private static byte[] decoded(String content) {
    return Base64.getDecoder().decode(content.strip());
  }

  private static KeyFactory factory() throws GeneralSecurityException {
    return KeyFactory.getInstance("RSA");
  }
}
