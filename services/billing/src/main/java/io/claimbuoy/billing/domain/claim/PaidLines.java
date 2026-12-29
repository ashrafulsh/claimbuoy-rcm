package io.claimbuoy.billing.domain.claim;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

public final class PaidLines {

  public enum Line {
    OPEN,
    PAID,
    PARTLY_DENIED,
    DENIED;

    public static Line of(Long allowedCents, Long deniedCents) {
      if (allowedCents == null || deniedCents == null) {
        return OPEN;
      }
      if (deniedCents <= 0) {
        return PAID;
      }
      return allowedCents == 0 ? DENIED : PARTLY_DENIED;
    }
  }

  private PaidLines() {}

  public static boolean isUndecided(Collection<Line> lines) {
    return lines.stream().allMatch(line -> line == Line.OPEN);
  }

  public static ClaimState stateOf(Collection<Line> lines) {
    Set<Line> kinds =
        lines.stream().collect(Collectors.toCollection(() -> EnumSet.noneOf(Line.class)));
    if (kinds.equals(EnumSet.of(Line.DENIED))) {
      return ClaimState.ADJUDICATED_DENIED;
    }
    return kinds.equals(EnumSet.of(Line.PAID))
        ? ClaimState.ADJUDICATED_PAID
        : ClaimState.ADJUDICATED_PARTIAL;
  }
}
