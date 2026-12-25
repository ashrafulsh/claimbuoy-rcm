package io.claimbuoy.billing.domain;

import io.claimbuoy.billing.domain.pricing.CodeMatch;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

public record AuthNeed(Result result, UUID authorization, Integer unitsLeft) {

  public enum Result {
    NOT_NEEDED,
    COVERED,
    MISSING,
    EXPIRED,
    NOT_ENOUGH_UNITS
  }

  public record Granted(UUID authorization, String code, int approved, int used, Days valid) {

    public int left() {
      return approved - used;
    }

    private LocalDate end() {
      return valid.last() == null ? LocalDate.MAX : valid.last();
    }
  }

  public static AuthNeed of(
      List<String> masks, List<Granted> granted, String code, LocalDate on, int units) {
    if (masks.isEmpty() || !new CodeMatch(masks).covers(code)) {
      return new AuthNeed(Result.NOT_NEEDED, null, null);
    }
    List<Granted> known =
        granted.stream()
            .filter(one -> one.code().equals(code))
            .sorted(Comparator.comparing(Granted::end))
            .toList();
    return first(known, one -> one.valid().contains(on) && one.left() >= units, Result.COVERED)
        .or(() -> first(known, one -> one.valid().contains(on), Result.NOT_ENOUGH_UNITS))
        .or(() -> first(known.reversed(), one -> one.end().isBefore(on), Result.EXPIRED))
        .orElseGet(() -> new AuthNeed(Result.MISSING, null, null));
  }

  private static Optional<AuthNeed> first(
      List<Granted> known, Predicate<Granted> wanted, Result result) {
    return known.stream()
        .filter(wanted)
        .findFirst()
        .map(one -> new AuthNeed(result, one.authorization(), one.left()));
  }
}
