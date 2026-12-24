package io.claimbuoy.x12;

import java.math.BigDecimal;
import java.util.regex.Pattern;

public final class Cents {
  private static final Pattern AMOUNT =
      Pattern.compile("-?(?:[0-9]{1,18}(?:\\.[0-9]{0,18})?|\\.[0-9]{1,18})");

  static final long MOST = 1_000_000_000_000L;

  private Cents() {}

  public static long parse(String text) {
    if (!AMOUNT.matcher(text).matches()) {
      throw new ArithmeticException("not an amount");
    }
    long cents = new BigDecimal(text).movePointRight(2).longValueExact();
    if (Math.abs(cents) >= MOST) {
      throw new ArithmeticException("too large");
    }
    return cents;
  }

  public static String format(long cents) {
    BigDecimal amount = BigDecimal.valueOf(cents, 2);
    return cents % 100 == 0 ? Long.toString(cents / 100) : amount.toPlainString();
  }
}
