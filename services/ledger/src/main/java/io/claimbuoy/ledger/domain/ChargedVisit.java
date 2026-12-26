package io.claimbuoy.ledger.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

public record ChargedVisit(
    UUID encounter,
    UUID practice,
    UUID payer,
    UUID patientAccount,
    LocalDate serviceDate,
    List<ChargedLine> lines) {

  public record ChargedLine(UUID id, long cents) {}

  public ChargedVisit {
    lines = lines.stream().filter(line -> line.cents() != 0).toList();
  }

  public boolean isFree() {
    return lines.isEmpty();
  }

  public JournalEntry entry(LocalDate day) {
    long charged = lines.stream().mapToLong(ChargedLine::cents).reduce(0, Math::addExact);
    Account open = payer == null ? Account.AR_PATIENT : Account.AR_INSURANCE;
    return new JournalEntry(
        practice,
        EntryKind.CHARGE,
        day,
        new Source(SourceType.ENCOUNTER, encounter, 1),
        null,
        null,
        Stream.concat(
                lines.stream().map(line -> new JournalLine(open, line.cents(), about(line.id()))),
                Stream.of(charged)
                    .map(cents -> new JournalLine(Account.CHARGES, -cents, about(null))))
            .toList());
  }

  private Dimensions about(UUID line) {
    return new Dimensions(line, encounter, null, payer, patientAccount, null, serviceDate);
  }
}
