package io.claimbuoy.billing.domain;

public sealed interface CodeRow {

  enum Basis {
    LINE,
    DAY
  }

  long line();

  record Entry(long line, String code, String description, Days effective) implements CodeRow {}

  record Pair(
      long line, String columnOne, String columnTwo, boolean modifierAllowed, Days effective)
      implements CodeRow {}

  record Units(long line, String code, int most, Basis basis) implements CodeRow {}
}
