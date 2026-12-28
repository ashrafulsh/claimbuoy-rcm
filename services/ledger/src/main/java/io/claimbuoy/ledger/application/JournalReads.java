package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface JournalReads {

  record Wanted(
      UUID practice, UUID encounter, UUID claim, Account account, LocalDate from, LocalDate to) {}

  record Place(LocalDate day, UUID id) {

    static Place of(String cursor) {
      String after = Page.after(cursor);
      if (after.isEmpty()) {
        return null;
      }
      String[] parts = after.split(" ", 2);
      try {
        LocalDate day = LocalDate.parse(parts[0]);
        if (Faults.isInCalendar(day)) {
          return new Place(day, UUID.fromString(parts[parts.length - 1]));
        }
      } catch (DateTimeException | IllegalArgumentException wrong) {
        throw Page.wrongCursor();
      }
      throw Page.wrongCursor();
    }
  }

  record Head(
      UUID id,
      UUID practice,
      EntryKind kind,
      LocalDate day,
      LocalDate askedDay,
      Instant postedAt,
      long debitCents,
      long receivableCents) {}

  record NamedLine(JournalLine line, String payerName) {}

  record Full(Head head, UUID reverses, UUID reversedBy, String reason, List<NamedLine> lines) {

    public Full with(List<NamedLine> all) {
      return new Full(head, reverses, reversedBy, reason, all);
    }
  }

  record Balance(
      String key,
      Account account,
      UUID chargeLine,
      UUID payer,
      String payerName,
      UUID patientAccount,
      LocalDate serviceDate,
      long cents) {}

  List<Head> page(Wanted wanted, Place after, int most);

  Optional<Full> find(UUID id);

  List<Balance> balances(UUID practice, Account account, UUID encounter, String after, int most);
}
