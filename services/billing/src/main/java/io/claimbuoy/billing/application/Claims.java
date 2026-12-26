package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimStore.Batch;
import io.claimbuoy.billing.application.ClaimStore.Detail;
import io.claimbuoy.billing.application.ClaimStore.Due;
import io.claimbuoy.billing.application.ClaimStore.Filter;
import io.claimbuoy.billing.application.ClaimStore.RejectGroup;
import io.claimbuoy.billing.application.ClaimStore.Shown;
import io.claimbuoy.billing.application.ClaimStore.View;
import io.claimbuoy.billing.domain.claim.Deadline;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

public class Claims {

  private static final int MOST_GROUPS = 50;

  private final ClaimStore store;
  private final Scrubs scrubs;
  private final MeterRegistry metrics;
  private final Audit audit;
  private final Clock clock;

  public Claims(ClaimStore store, Scrubs scrubs, MeterRegistry metrics, Audit audit, Clock clock) {
    this.store = store;
    this.scrubs = scrubs;
    this.metrics = metrics;
    this.audit = audit;
    this.clock = clock;
  }

  @Audited(AuditAction.CLAIM_VIEWED)
  @Transactional(readOnly = true)
  public Detail view(UUID id) {
    Detail known = store.detail(id).orElseThrow(Problems::notFound);
    audit
        .note(AuditSubject.CLAIM, id, known.practice())
        .with(AuditField.PATIENT, known.shown().patient());
    return known;
  }

  @Audited(AuditAction.CLAIMS_LISTED)
  @Transactional(readOnly = true)
  public Page<Shown> page(Filter filter, Integer limit, String cursor) {
    int size = Page.size(limit);
    List<Shown> found = store.page(filter, Encounters.place(cursor), size + 1, clock.instant());
    audit
        .note(AuditSubject.PRACTICE, filter.practice(), filter.practice())
        .with(AuditField.FILTERS, filter.view())
        .with(AuditField.COUNT, Math.min(found.size(), size));
    return Page.of(
        found,
        size,
        one ->
            (filter.view() == View.FILING_NEAR ? one.due() : one.serviceDate()) + " " + one.id());
  }

  @NotAudited(because = "it counts and names nobody")
  @Transactional(readOnly = true)
  public List<RejectGroup> rejectGroups(UUID practice, UUID payer) {
    return store.rejectGroups(practice, payer, MOST_GROUPS);
  }

  @NotAudited(because = "the check of the visit records it")
  @Transactional
  public void check(UUID id) {
    Detail known = store.detail(id).orElseThrow(Problems::notFound);
    scrubs.scrub(known.shown().encounter());
  }

  @NotAudited(because = "it counts and names nobody")
  @Transactional(readOnly = true)
  public Batch batch(UUID id) {
    return store.batches(List.of(id)).stream().findFirst().orElseThrow(Problems::notFound);
  }

  @NotAudited(because = "it names dates and no patient")
  @Transactional(readOnly = true)
  public Page<Due> deadlines(
      UUID practice, Deadline.State state, LocalDate before, Integer limit, String cursor) {
    new Faults()
        .unless(Faults.isInCalendar(before), "#/before", "Choose a day from 0001 to 9999.")
        .raise();
    int size = Page.size(limit);
    return Page.of(
        store.deadlines(practice, state, before, Encounters.place(cursor), size + 1),
        size,
        one -> one.due() + " " + one.id());
  }

  @NotAudited(because = "the clock did it, nobody asked")
  @Transactional
  public void missDeadlines() {
    int missed = store.missDeadlines(clock.instant());
    if (missed > 0) {
      metrics.counter("cb.deadlines.missed").increment(missed);
    }
  }
}
