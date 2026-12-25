package io.claimbuoy.billing.adapter.out.jdbc;

import java.util.Locale;

final class Like {

  private Like() {}

  static String literal(String text) {
    return text.toLowerCase(Locale.ROOT).replaceAll("([\\\\%_])", "\\\\$1");
  }
}
