package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.EncounterStore.Place;
import io.claimbuoy.billing.application.ScrubStore.Finding;
import io.claimbuoy.billing.application.ScrubStore.Group;
import io.claimbuoy.billing.application.ScrubStore.Outcome;
import io.claimbuoy.billing.application.ScrubStore.Run;
import io.claimbuoy.billing.application.ScrubStore.Shown;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.scrub.ScrubFacts;
import io.claimbuoy.billing.domain.scrub.ScrubFinding;
import io.claimbuoy.billing.domain.scrub.ScrubRule;
import io.claimbuoy.billing.domain.scrub.ScrubSubject;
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
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

public class Scrubs {

  private final ScrubStore store;
  private final RuleSets rules;
  private final ClaimFlow claims;
  private final MeterRegistry metrics;
  private final Audit audit;
  private final Clock clock;
  private final Timer time;

  public Scrubs(
      ScrubStore store,
      RuleSets rules,
      ClaimFlow claims,
      MeterRegistry metrics,
      Audit audit,
      Clock clock) {
    this.store = store;
    this.rules = rules;
    this.claims = claims;
    this.metrics = metrics;
    this.audit = audit;
    this.clock = clock;
    this.time = metrics.timer("cb.scrub");
  }

  @Audited(AuditAction.SCRUB_RUN)
  @Transactional
  public Run scrub(UUID encounter) {
    Run run = check(encounter);
    note(run);
    return run;
  }

  @NotAudited(because = "whoever makes a visit final records that")
  @Transactional
  public Run check(UUID encounter) {
    ScrubFacts facts = store.hold(encounter).orElseThrow(Problems::notFound);
    if (facts.state() == Encounter.State.VOIDED) {
      throw refused("encounter-voided", "This visit was taken back. There is no claim to check.");
    }
    Instant now = clock.instant();
    RuleSets.InForce set = rules.inForce(facts.today(now));
    long begun = System.nanoTime();
    Map<UUID, List<ScrubFinding>> findings = set.findings(facts, now);
    long nanos = System.nanoTime() - begun;
    time.record(nanos, TimeUnit.NANOSECONDS);
    findings
        .values()
        .forEach(
            all ->
                all.forEach(
                    one ->
                        metrics
                            .counter("cb.scrub.findings", "severity", one.severity().name())
                            .increment()));
    ScrubSubject subject = facts.subject(now);
    UUID run =
        store.save(
            new Outcome(
                facts,
                set,
                subject.hash(facts.state()),
                subject.contentHash(),
                findings,
                (int) Math.min(TimeUnit.NANOSECONDS.toMicros(nanos), Integer.MAX_VALUE),
                now));
    return told(store.run(run).orElseThrow());
  }

  private Run told(Run run) {
    claims.checked(run.encounter(), run.hasErrors(), run.isFirstPass());
    return run;
  }

  @NotAudited(because = "whoever saves the visit records that")
  @Transactional
  public void recheck(UUID encounter) {
    if (store.latest(encounter).isPresent()) {
      check(encounter);
    }
  }

  @Audited(AuditAction.SCRUB_VIEWED)
  @Transactional(readOnly = true)
  public Run view(UUID id) {
    Run run = store.run(id).orElseThrow(Problems::notFound);
    note(run);
    return run;
  }

  @Audited(AuditAction.SCRUB_VIEWED)
  @Transactional(readOnly = true)
  public Run latest(UUID encounter) {
    Run run = store.latest(encounter).orElseThrow(Problems::notFound);
    note(run);
    return run;
  }

  private void note(Run run) {
    audit
        .note(AuditSubject.ENCOUNTER, run.encounter(), run.practice())
        .with(AuditField.VERSION, run.setNumber())
        .with(AuditField.COUNT, run.findings().size());
  }

  @Audited(AuditAction.SCRUB_FINDING_OVERRIDDEN)
  @Transactional
  public Run override(UUID finding, String reason) {
    new Faults().text(reason, "#/reason", 1, 200).raise();
    Finding known = store.finding(finding).orElseThrow(Problems::notFound);
    if (!known.isOfLatestRun()) {
      throw refused("finding-old", "The claim was checked again. Look at the newer findings.");
    }
    if (known.code().startsWith("EDI-")) {
      throw refused("only-rules", "The file cannot carry this. Correct it, then check again.");
    }
    if (known.severity() != ScrubRule.Severity.ERROR) {
      throw refused("only-errors", "A warning stops nothing, so there is nothing to override.");
    }
    if (!store.override(finding, reason, clock.instant())) {
      throw refused("finding-overridden", "Somebody accepted this finding already.");
    }
    audit
        .note(AuditSubject.SCRUB_FINDING, finding, known.practice())
        .with(AuditField.CODE, known.code())
        .with(AuditField.REASON, "given");
    return told(store.latest(known.encounter()).orElseThrow());
  }

  @NotAudited(because = "it counts and names nobody")
  @Transactional(readOnly = true)
  public List<Group> groups(UUID practice) {
    return store.groups(practice);
  }

  @Audited(AuditAction.SCRUB_FINDINGS_LISTED)
  @Transactional(readOnly = true)
  public Page<Shown> page(UUID practice, String code, String cursor, Integer limit) {
    int size = Page.size(limit);
    List<Shown> found = store.page(practice, code, place(cursor), size + 1);
    audit
        .note(AuditSubject.PRACTICE, practice, practice)
        .with(AuditField.CODE, code)
        .with(AuditField.COUNT, Math.min(found.size(), size));
    return Page.of(found, size, one -> one.serviceDate() + " " + one.finding());
  }

  private static Place place(String cursor) {
    return Encounters.place(cursor);
  }

  private static ErrorResponseException refused(String code, String detail) {
    return Problems.refusal(HttpStatus.CONFLICT, code, detail);
  }
}
