package io.claimbuoy.edi.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class ExchangeSignature {

  private static final String ALGORITHM = "HmacSHA256";

  private ExchangeSignature() {}

  public static String of(
      String secret, String timestamp, String method, String path, String bodyHash) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(new SecretKeySpec(secret.getBytes(UTF_8), ALGORITHM));
      byte[] signed =
          mac.doFinal(String.join("\n", timestamp, method, path, bodyHash).getBytes(UTF_8));
      return "v1=" + HexFormat.of().formatHex(signed);
    } catch (GeneralSecurityException impossible) {
      throw new IllegalStateException("this machine cannot sign", impossible);
    }
  }
}
