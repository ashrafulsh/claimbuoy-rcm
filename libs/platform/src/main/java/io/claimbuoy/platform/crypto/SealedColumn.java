package io.claimbuoy.platform.crypto;

import java.util.UUID;
import java.util.stream.Stream;

public record SealedColumn(String table, String column, String key) {

  public SealedColumn {
    if (!Stream.of(table, column, key).allMatch(name -> name.matches("[a-z][a-z0-9_]*"))) {
      throw new IllegalArgumentException("a sealed column has plain names");
    }
  }

  public SealedColumn(String table, String column) {
    this(table, column, "id");
  }

  String place(String service, UUID row) {
    return String.join("|", service, table, column, row.toString());
  }
}
