package io.claimbuoy.ledger.domain;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record JournalEntry(
    UUID practice,
    EntryKind kind,
    LocalDate day,
    Source source,
    UUID reverses,
    String reason,
    List<JournalLine> lines) {

  private static final int MOST_LINES = 5_000;
  private static final int FIRST_YEAR = 1990;
  private static final int LAST_YEAR = 2199;

  public JournalEntry {
    Objects.requireNonNull(practice);
    Objects.requireNonNull(kind);
    Objects.requireNonNull(source);
    lines = List.copyOf(lines);
    if (day.getYear() < FIRST_YEAR || day.getYear() > LAST_YEAR) {
      throw new IllegalArgumentException("The day " + day + " is outside the calendar.");
    }
    if (lines.size() < 2 || lines.size() > MOST_LINES) {
      throw new IllegalArgumentException("An entry has 2 to " + MOST_LINES + " lines.");
    }
    BigInteger sum =
        lines.stream()
            .map(line -> BigInteger.valueOf(line.cents()))
            .reduce(BigInteger.ZERO, BigInteger::add);
    if (sum.signum() != 0) {
      throw new IllegalArgumentException("The lines sum to " + sum + " cents, not to 0.");
    }
  }

  public JournalEntry mirror(UUID known, EntryKind undone, LocalDate on) {
    return new JournalEntry(
        practice,
        undone,
        on,
        source,
        Objects.requireNonNull(known),
        null,
        lines.stream().map(JournalLine::mirror).toList());
  }
}
