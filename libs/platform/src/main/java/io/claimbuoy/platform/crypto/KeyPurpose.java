package io.claimbuoy.platform.crypto;

import java.util.Locale;

public enum KeyPurpose {
  FIELD,
  FILE,
  TRANSIT,
  BLIND;

  String column() {
    return name().toLowerCase(Locale.ROOT);
  }

  static KeyPurpose of(String column) {
    return valueOf(column.toUpperCase(Locale.ROOT));
  }
}
