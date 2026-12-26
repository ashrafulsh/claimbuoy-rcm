package io.claimbuoy.billing.domain;

import io.claimbuoy.billing.domain.claim.CategoryRole;

public sealed interface CodeRow {

  enum Basis {
    LINE,
    DAY
  }

  long line();

  record Entry(long line, String code, String description, Days effective, CategoryRole role)
      implements CodeRow {

    public Entry(long line, String code, String description, Days effective) {
      this(line, code, description, effective, null);
    }
  }

  record Pair(
      long line, String columnOne, String columnTwo, boolean modifierAllowed, Days effective)
      implements CodeRow {}

  record Units(long line, String code, int most, Basis basis) implements CodeRow {}
}
