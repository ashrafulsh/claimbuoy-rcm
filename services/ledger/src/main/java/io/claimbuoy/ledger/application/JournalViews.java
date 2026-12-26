package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.JournalReads.Balance;
import io.claimbuoy.ledger.application.JournalReads.Full;
import io.claimbuoy.ledger.application.JournalReads.Head;
import io.claimbuoy.ledger.application.JournalReads.Place;
import io.claimbuoy.ledger.application.JournalReads.Wanted;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

public class JournalViews {

  private static final int LONGEST_KEY = 73;
  private static final String CALENDAR = "Choose a day from the year 1 to 9999.";

  private final JournalReads reads;
  private final Audit audit;

  public JournalViews(JournalReads reads, Audit audit) {
    this.reads = reads;
    this.audit = audit;
  }

  @Audited(AuditAction.JOURNAL_VIEWED)
  @Transactional(readOnly = true)
  public Page<Head> page(Wanted wanted, Integer limit, String cursor) {
    new Faults()
        .unless(Faults.isInCalendar(wanted.from()), "#/from", CALENDAR)
        .unless(Faults.isInCalendar(wanted.to()), "#/to", CALENDAR)
        .raise();
    int size = Page.size(limit);
    List<Head> found = reads.page(wanted, place(cursor), size + 1);
    looked(wanted.practice(), wanted.encounter(), Math.min(found.size(), size));
    return Page.of(found, size, one -> one.day() + " " + one.id());
  }

  @Audited(AuditAction.JOURNAL_VIEWED)
  @Transactional(readOnly = true)
  public Full entry(UUID id) {
    Full entry = reads.find(id).orElseThrow(Problems::notFound);
    audit
        .note(AuditSubject.JOURNAL_ENTRY, id, entry.head().practice())
        .with(AuditField.KIND, entry.head().kind());
    return entry;
  }

  @Audited(AuditAction.JOURNAL_VIEWED)
  @Transactional(readOnly = true)
  public Page<Balance> balances(
      UUID practice, Account account, UUID encounter, Integer limit, String cursor) {
    int size = Page.size(limit);
    String after = Page.after(cursor);
    if (after.length() > LONGEST_KEY || after.indexOf('\0') >= 0) {
      throw Page.wrongCursor();
    }
    List<Balance> found = reads.balances(practice, account, encounter, after, size + 1);
    looked(practice, encounter, Math.min(found.size(), size));
    return Page.of(found, size, Balance::key);
  }

  private void looked(UUID practice, UUID encounter, int count) {
    audit
        .note(
            encounter == null ? AuditSubject.PRACTICE : AuditSubject.ENCOUNTER,
            Objects.requireNonNullElse(encounter, practice),
            practice)
        .with(AuditField.COUNT, count);
  }

  private static Place place(String cursor) {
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
