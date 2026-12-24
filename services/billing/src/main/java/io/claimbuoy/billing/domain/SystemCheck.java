package io.claimbuoy.billing.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

public record SystemCheck(Instant startedAt, Set<Tier> expected, Map<Tier, Integer> answers) {

  public static final Duration LIMIT = Duration.ofSeconds(15);

  public SystemCheck {
    expected = Set.copyOf(expected);
    answers = Map.copyOf(answers);
  }

  public static SystemCheck startedAt(Instant start, Set<Tier> expected) {
    return new SystemCheck(start, expected, Map.of());
  }

  public SystemCheck answered(Tier tier, Instant now) {
    if (!expects(tier) || answers.containsKey(tier) || isOver(now)) {
      return this;
    }
    Map<Tier, Integer> known = new EnumMap<>(Tier.class);
    known.putAll(answers);
    known.put(tier, (int) Math.max(0, Duration.between(startedAt, now).toMillis()));
    return new SystemCheck(startedAt, expected, known);
  }

  public CheckStatus statusAt(Instant now) {
    if (missing().isEmpty()) {
      return CheckStatus.PASSED;
    }
    return isOver(now) ? CheckStatus.FAILED : CheckStatus.RUNNING;
  }

  public Set<Tier> missing() {
    Set<Tier> missing = EnumSet.noneOf(Tier.class);
    missing.addAll(expected);
    missing.removeAll(answers.keySet());
    return missing;
  }

  public boolean expects(Tier tier) {
    return expected.contains(tier);
  }

  public OptionalInt millisecondsOf(Tier tier) {
    Integer milliseconds = answers.get(tier);
    return milliseconds == null ? OptionalInt.empty() : OptionalInt.of(milliseconds);
  }

  private boolean isOver(Instant now) {
    return !now.isBefore(startedAt.plus(LIMIT));
  }
}
