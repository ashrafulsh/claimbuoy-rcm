package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.CoverageRules.Wanted;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Coverages;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditNote;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

public class PatientCoverages {

  public record Seen(Coverages coverages, Map<UUID, String> payerNames, LocalDate today) {}

  private static final int MOST_OF_ONE_PATIENT = 100;

  private final PatientStore store;
  private final ClaimStore claims;
  private final PayerStore payers;
  private final CoverageRules rules;
  private final PatientEvents events;
  private final Audit audit;
  private final Clock clock;

  public PatientCoverages(
      PatientStore store,
      ClaimStore claims,
      PayerStore payers,
      CoverageRules rules,
      PatientEvents events,
      Audit audit,
      Clock clock) {
    this.store = store;
    this.claims = claims;
    this.payers = payers;
    this.rules = rules;
    this.events = events;
    this.audit = audit;
    this.clock = clock;
  }

  @Audited(AuditAction.COVERAGE_VIEWED)
  @Transactional(readOnly = true)
  public Seen view(UUID patient) {
    Patient known = patient(patient);
    audit.note(AuditSubject.PATIENT, patient, known.practiceId());
    List<Coverage> coverages = store.coverages(patient);
    return new Seen(
        new Coverages(coverages),
        payers.names(
            coverages.stream()
                .map(coverage -> coverage.terms().payerId())
                .collect(Collectors.toSet())),
        LocalDate.now(clock));
  }

  @Audited(AuditAction.COVERAGE_ADDED)
  @Transactional
  public Coverage add(UUID patient, Wanted wanted) {
    Patient known = patient(patient);
    if (store.coverages(patient).size() >= MOST_OF_ONE_PATIENT) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "too-many-coverages", "A patient has at most 100 coverages.");
    }
    Coverage added = store.addCoverages(known, List.of(rules.checked(wanted, "#"))).getFirst();
    described(note(added), added.terms());
    events.changed(List.of(added));
    return added;
  }

  @Audited(AuditAction.COVERAGE_CHANGED)
  @Transactional
  public Coverage change(UUID id, String ifMatch, Wanted wanted, Patient.Status status) {
    Coverage known = asRead(id, ifMatch);
    new Faults().unless(status != null, "#/status", "Choose a state.").raise();
    Coverage.Terms fresh = rules.checked(wanted, "#/content");
    if (!fresh.isSameButDays(known.terms()) && claims.isCoverageOut(id)) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "coverage-used",
          "A claim was sent with this coverage. Replace it from a day on instead.");
    }
    boolean isMoved =
        !fresh.payerId().equals(known.terms().payerId()) || fresh.order() != known.terms().order();
    if (isMoved && claims.isCoverageClaimed(id)) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "coverage-claimed",
          "A claim was made for this coverage. Take its visit back, end this coverage and add the right one.");
    }
    return saved(known, fresh, status);
  }

  @Audited(AuditAction.COVERAGE_REPLACED)
  @Transactional
  public Coverage replace(UUID id, String ifMatch, Wanted wanted) {
    Coverage known = asRead(id, ifMatch);
    Coverage.Terms old = known.terms();
    Coverage.Terms fresh = rules.checked(wanted, "#");
    new Faults()
        .unless(
            known.covers(fresh.effective().first())
                && fresh.effective().first().isAfter(old.effective().first()),
            "#/firstDay",
            "Choose a day after the first one on which the old coverage is valid.")
        .unless(fresh.order() == old.order(), "#/order", "The new coverage keeps the order.")
        .raise();
    saved(
        known,
        new Coverage.Terms(
            old.payerId(),
            old.order(),
            old.relationship(),
            old.memberId(),
            old.subscriber(),
            new Days(old.effective().first(), fresh.effective().first().minusDays(1))),
        known.status());
    Coverage added = store.addCoverages(patient(known.patientId()), List.of(fresh)).getFirst();
    described(note(added), fresh);
    events.changed(List.of(added));
    return added;
  }

  private Coverage saved(Coverage known, Coverage.Terms wanted, Patient.Status status) {
    Coverage.Terms old = known.terms();
    note(known)
        .changed(AuditField.PAYER, old.payerId(), wanted.payerId())
        .changed(AuditField.ORDER, old.order(), wanted.order())
        .changed(AuditField.RELATIONSHIP, old.relationship(), wanted.relationship())
        .changed(AuditField.MEMBER_ID, old.memberId(), wanted.memberId())
        .changed(AuditField.SUBSCRIBER, old.subscriber(), wanted.subscriber())
        .changed(AuditField.EFFECTIVE, old.effective().text(), wanted.effective().text())
        .changed(AuditField.STATUS, known.status(), status);
    Coverage saved =
        store.save(
            new Coverage(
                known.id(),
                known.practiceId(),
                known.patientId(),
                wanted,
                status,
                known.version()));
    events.changed(List.of(saved));
    return saved;
  }

  private static void described(AuditNote note, Coverage.Terms terms) {
    note.with(AuditField.PAYER, terms.payerId())
        .with(AuditField.ORDER, terms.order())
        .with(AuditField.RELATIONSHIP, terms.relationship())
        .with(AuditField.MEMBER_ID, terms.memberId())
        .with(AuditField.EFFECTIVE, terms.effective().text());
  }

  private AuditNote note(Coverage coverage) {
    return audit
        .note(AuditSubject.COVERAGE, coverage.id(), coverage.practiceId())
        .with(AuditField.PATIENT, coverage.patientId());
  }

  private Coverage asRead(UUID id, String ifMatch) {
    Coverage known = store.coverage(id).orElseThrow(Problems::notFound);
    EntityTags.require(ifMatch, known.version());
    return known;
  }

  private Patient patient(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }
}
