package io.claimbuoy.ledger.domain;

import java.util.List;
import java.util.UUID;

public record Move(
    UUID entry, EntryKind kind, UUID chargeLine, long leftCents, List<JournalLine> lines) {

  public Move {
    if (leftCents < 1) {
      throw new IllegalArgumentException("Nothing of this move is left.");
    }
    lines = List.copyOf(lines);
  }

  public List<JournalLine> undone() {
    return lines.stream()
        .map(
            line ->
                new JournalLine(
                    line.account(), line.cents() > 0 ? -leftCents : leftCents, line.about()))
        .toList();
  }

  boolean isCredit() {
    return lines.stream().anyMatch(line -> line.account() == Account.PATIENT_UNAPPLIED);
  }
}
