package io.claimbuoy.edi.domain;

import java.math.BigInteger;
import java.util.Locale;
import java.util.UUID;

public final class LineId {

  private static final int DIGITS = 36;
  private static final int HEX = 16;

  private LineId() {}

  public static String of(UUID line) {
    return new BigInteger(line.toString().replace("-", ""), HEX)
        .toString(DIGITS)
        .toUpperCase(Locale.ROOT);
  }
}
