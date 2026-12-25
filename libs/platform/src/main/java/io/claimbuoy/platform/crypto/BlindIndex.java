package io.claimbuoy.platform.crypto;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.GeneralSecurityException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import javax.crypto.Mac;

public final class BlindIndex {

  private static final String ALGORITHM = "HmacSHA256";

  private static final Pattern APOSTROPHES = Pattern.compile("[\\u2018\\u2019\\u02BC\\u00B4`]");

  private final Supplier<DataKey> key;

  BlindIndex(Supplier<DataKey> key) {
    this.key = key;
  }

  public byte[] of(String label, String... values) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(key.get().secret());
      mac.update(label.getBytes(UTF_8));
      for (String value : values) {
        mac.update((byte) 0);
        mac.update(normal(value).getBytes(UTF_8));
      }
      return mac.doFinal();
    } catch (GeneralSecurityException impossible) {
      throw new IllegalStateException("this machine cannot make a blind index", impossible);
    }
  }

  private static String normal(String value) {
    return Normalizer.normalize(APOSTROPHES.matcher(value).replaceAll("'"), Normalizer.Form.NFKC)
        .replaceAll("[\\p{Z}\\p{Cntrl}]+", " ")
        .strip()
        .toUpperCase(Locale.ROOT);
  }
}
