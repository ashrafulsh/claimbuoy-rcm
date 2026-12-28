package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.PeriodStore.Kept;
import io.claimbuoy.ledger.domain.Period;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditNote;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

public class Periods {

  private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

  public record Shown(Kept period, boolean mayClose) {}

  private final PeriodStore store;
  private final PracticeDays practices;
  private final MoneyEvents events;
  private final Audit audit;
  private final Clock clock;

  public Periods(
      PeriodStore store, PracticeDays practices, MoneyEvents events, Audit audit, Clock clock) {
    this.store = store;
    this.practices = practices;
    this.events = events;
    this.audit = audit;
    this.clock = clock;
  }

  @Transactional(readOnly = true)
  public Page<Shown> page(UUID practice, Integer limit, String cursor) {
    int size = Page.size(limit);
    List<Kept> found = store.page(practice, month(cursor), size + 1);
    LocalDate today = found.isEmpty() ? null : today(practice);
    return Page.of(
        found.stream().map(kept -> shown(kept, today)).toList(),
        size,
        shown -> shown.period().month().toString());
  }

  @Audited(AuditAction.PERIOD_CLOSED)
  @Transactional
  public Shown close(UUID id, String ifMatch) {
    Kept known = known(id, ifMatch);
    if (known.isClosed()) {
      throw Problems.refusal(HttpStatus.CONFLICT, "period-closed", "This month is closed already.");
    }
    LocalDate today = today(known.practice());
    if (!Period.isOver(known.month(), today)) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "period-not-over", "A month can be closed when it is over.");
    }
    if (!store.close(id, known.version(), TenantContext.require().actor())) {
      throw EntityTags.stale();
    }
    if (store.hasOpenExceptions(known.practice(), known.month())) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "exceptions-open",
          "Payments of this month still wait for a person. Solve them first.");
    }
    events.periodClosed(known.practice(), known.month());
    note(known).with(AuditField.STATUS, "CLOSED");
    return shown(found(id), today);
  }

  @Audited(AuditAction.PERIOD_REOPENED)
  @Transactional
  public Shown reopen(UUID id, String ifMatch, String reason) {
    Kept known = known(id, ifMatch);
    new Faults()
        .text(reason, "#/reason", 1, 200)
        .unless(
            !CONTROL.matcher(reason == null ? "" : reason).find(),
            "#/reason",
            "Write one line of text.")
        .raise();
    if (!known.isClosed()) {
      throw Problems.refusal(HttpStatus.CONFLICT, "period-open", "This month is open already.");
    }
    if (!store.reopen(id, known.version(), reason, TenantContext.require().actor())) {
      throw EntityTags.stale();
    }
    events.periodReopened(known.practice(), known.month());
    note(known).with(AuditField.STATUS, "OPEN").with(AuditField.REASON, "given");
    return shown(found(id), today(known.practice()));
  }

  private AuditNote note(Kept period) {
    return audit
        .note(AuditSubject.PERIOD, period.id(), period.practice())
        .with(AuditField.EFFECTIVE, period.month().toString());
  }

  private Kept known(UUID id, String ifMatch) {
    Kept known = found(id);
    EntityTags.require(ifMatch, known.version());
    return known;
  }

  private Kept found(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  private static Shown shown(Kept period, LocalDate today) {
    return new Shown(period, !period.isClosed() && Period.isOver(period.month(), today));
  }

  private LocalDate today(UUID practice) {
    return practices
        .today(practice, clock.instant())
        .orElseThrow(() -> new IllegalStateException("A month of a practice that is not known."));
  }

  private static LocalDate month(String cursor) {
    String after = Page.after(cursor);
    try {
      LocalDate month = after.isEmpty() ? null : LocalDate.parse(after);
      if (Faults.isInCalendar(month)) {
        return month;
      }
    } catch (DateTimeException wrong) {
      throw Page.wrongCursor();
    }
    throw Page.wrongCursor();
  }
}
