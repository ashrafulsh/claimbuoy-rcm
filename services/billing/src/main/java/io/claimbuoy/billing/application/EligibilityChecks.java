package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.PayerDesk.Question;
import io.claimbuoy.billing.application.PayerDesk.Silent;
import io.claimbuoy.billing.application.PayerDesk.Words;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.EligibilityCheck;
import io.claimbuoy.billing.domain.EligibilityCheck.Findings;
import io.claimbuoy.billing.domain.EligibilityCheck.State;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditNote;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

public class EligibilityChecks {

  private record Begun(EligibilityCheck check, Question question, Duration restOfTheDay) {}

  public static final String GENERAL = "ZA";
  static final Duration LONGEST_WAIT = Duration.ofHours(6);

  private static final Duration LONGEST_QUEUE = Duration.ofHours(1);
  private static final Pattern SERVICE_TYPE = Pattern.compile("[A-Z0-9]{1,2}");
  private static final Duration LONGEST_CALL = Duration.ofMinutes(1);
  private static final int AT_ONCE = 500;

  private final EligibilityStore store;
  private final PatientStore patients;
  private final PayerStore payers;
  private final PracticeStore practices;
  private final PatientCoverages coverages;
  private final PayerDesk desk;
  private final AnswerCache cache;
  private final Audit audit;
  private final Clock clock;
  private final Consumer<State> settled;
  private final TransactionTemplate transaction;

  public EligibilityChecks(
      EligibilityStore store,
      PatientStore patients,
      PayerStore payers,
      PracticeStore practices,
      PatientCoverages coverages,
      PayerDesk desk,
      AnswerCache cache,
      Audit audit,
      Clock clock,
      Consumer<State> settled,
      TransactionTemplate transaction) {
    this.store = store;
    this.patients = patients;
    this.payers = payers;
    this.practices = practices;
    this.coverages = coverages;
    this.desk = desk;
    this.cache = cache;
    this.audit = audit;
    this.clock = clock;
    this.settled = settled;
    this.transaction = transaction;
  }

  @Audited(AuditAction.ELIGIBILITY_CHECKED)
  public EligibilityCheck ask(UUID coverage, String serviceType, LocalDate onDate, boolean again) {
    Begun begun = transaction.execute(status -> begin(coverage, serviceType, onDate, again));
    if (begun.question() == null) {
      return begun.check();
    }
    try {
      EligibilityCheck answered =
          begun.check().answered(desk.ask(begun.question()), clock.instant());
      if (answered.state().isKeptForTheDay()) {
        cache.keep(answered, begun.restOfTheDay());
      }
      return answered;
    } catch (Silent silent) {
      return transaction.execute(status -> queued(begun.check().id()));
    }
  }

  private Begun begin(UUID id, String wantedType, LocalDate wantedDay, boolean again) {
    Coverage coverage = patients.coverage(id).orElseThrow(Problems::notFound);
    Practice practice = practices.find(coverage.practiceId()).orElseThrow();
    Instant now = clock.instant();
    ZoneId zone = ZoneId.of(practice.timeZone());
    LocalDate today = LocalDate.ofInstant(now, zone);
    String serviceType = wantedType == null ? GENERAL : wantedType;
    LocalDate onDate = wantedDay == null ? today : wantedDay;
    new Faults()
        .matches(serviceType, SERVICE_TYPE, "#/serviceType", "Write one or two letters or digits.")
        .unless(
            onDate.isAfter(today.minusYears(1)) && onDate.isBefore(today.plusYears(1)),
            "#/onDate",
            "Choose a day of the last or the next twelve months.")
        .raise();
    if (coverage.status() != Patient.Status.ACTIVE) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "coverage-inactive",
          "This coverage was entered by mistake. Check another one.");
    }
    AuditNote note =
        audit
            .note(AuditSubject.COVERAGE, coverage.id(), coverage.practiceId())
            .with(AuditField.PATIENT, coverage.patientId())
            .with(AuditField.SERVICE_TYPE, serviceType)
            .with(AuditField.SERVICE_DATE, onDate.toString());
    EligibilityCheck known = again ? null : knownToday(coverage, serviceType, onDate);
    if (known != null) {
      return new Begun(known, null, null);
    }
    return store
        .open(coverage, serviceType, onDate, now)
        .map(
            check -> {
              note.with(AuditField.KIND, "asked");
              return new Begun(
                  check,
                  question(check, coverage, practice),
                  Duration.between(now, today.plusDays(1).atStartOfDay(zone)));
            })
        .orElseGet(
            () ->
                new Begun(
                    store
                        .alreadyOpen(coverage.id(), serviceType, onDate)
                        .orElseThrow(EligibilityChecks::answeredJustNow),
                    null,
                    null));
  }

  private EligibilityCheck knownToday(Coverage coverage, String serviceType, LocalDate onDate) {
    UUID kept = cache.of(coverage.id(), serviceType, onDate).orElse(null);
    if (kept == null) {
      return null;
    }
    return store
        .newest(coverage.id(), serviceType, onDate)
        .filter(
            newest ->
                newest.id().equals(kept)
                    && newest.coverageVersion() == coverage.version()
                    && newest.state().isKeptForTheDay())
        .orElse(null);
  }

  private EligibilityCheck queued(UUID id) {
    desk.askLater(store.queue(id).stream().toList());
    return store.find(id).orElseThrow();
  }

  private Question question(EligibilityCheck check, Coverage coverage, Practice practice) {
    return new Question(
        check,
        coverage,
        patients.find(coverage.patientId()).orElseThrow(),
        payers.find(coverage.terms().payerId()).orElseThrow(),
        practice);
  }

  @Transactional(readOnly = true)
  public Question question(UUID id) {
    EligibilityCheck check = found(id);
    Coverage coverage = patients.coverage(check.coverageId()).orElseThrow();
    return question(check, coverage, practices.find(check.practiceId()).orElseThrow());
  }

  @Audited(AuditAction.ELIGIBILITY_VIEWED)
  @Transactional(readOnly = true)
  public EligibilityCheck view(UUID id) {
    EligibilityCheck check = found(id);
    note(check);
    return check;
  }

  @Audited(AuditAction.ELIGIBILITY_VIEWED)
  @Transactional(readOnly = true)
  public Page<EligibilityCheck> ofCoverage(UUID coverage, Integer limit, String cursor) {
    Coverage known = patients.coverage(coverage).orElseThrow(Problems::notFound);
    int size = Page.size(limit);
    audit
        .note(AuditSubject.COVERAGE, coverage, known.practiceId())
        .with(AuditField.PATIENT, known.patientId());
    return Page.of(
        store.ofCoverage(coverage, Page.afterId(cursor), size + 1),
        size,
        check -> check.id().toString());
  }

  @Audited(AuditAction.ELIGIBILITY_TEXT_READ)
  public Words words(UUID id) {
    EligibilityCheck check = transaction.execute(status -> found(id));
    note(check);
    return wordsOf(check);
  }

  @Audited(AuditAction.ELIGIBILITY_APPLIED)
  public Coverage apply(UUID id) {
    EligibilityCheck check = transaction.execute(status -> found(id));
    if (check.state().isOpen()) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "answer-on-its-way",
          "The answer is still on its way into this record. Try again in a moment.");
    }
    Coverage coverage =
        transaction.execute(status -> patients.coverage(check.coverageId())).orElseThrow();
    EntityTags.require(EntityTags.of(check.coverageVersion()), coverage.version());
    Coverage.Terms terms = coverage.terms();
    Days days = terms.effective();
    boolean ends = check.endsEarlierThan(days);
    String member = check.findings().otherMember() ? wordsOf(check).memberId() : terms.memberId();
    if (!ends && member.equals(terms.memberId())) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "nothing-to-apply", "The answer agrees with this coverage.");
    }
    note(check).with(AuditField.COVERAGE, coverage.id());
    return coverages.change(
        coverage.id(),
        EntityTags.of(check.coverageVersion()),
        new CoverageRules.Wanted(
            terms.payerId(),
            terms.order(),
            terms.relationship(),
            member,
            terms.subscriber(),
            days.first(),
            ends ? check.findings().endedOn() : days.last()),
        coverage.status());
  }

  private Words wordsOf(EligibilityCheck check) {
    try {
      return desk.words(check.id());
    } catch (Silent away) {
      throw Problems.refusal(
          HttpStatus.SERVICE_UNAVAILABLE,
          "answer-unavailable",
          "The text of this answer cannot be read right now. Try again in a moment.");
    }
  }

  @NotAudited(because = "ELIGIBILITY_CHECKED names the person who asked")
  @Transactional
  public void answered(Map<UUID, Findings> answers) {
    store.answer(answers, clock.instant()).forEach(settled);
  }

  @NotAudited(because = "ELIGIBILITY_CHECKED names the person who asked")
  @Transactional
  public void followUp() {
    Instant now = clock.instant();
    int givenUp = store.giveUp(now.minus(LONGEST_WAIT), now);
    for (int left = givenUp; left > 0; left--) {
      settled.accept(State.FAILED);
    }
    desk.askLater(
        store.queueSilentOnes(now.minus(LONGEST_CALL), now.minus(LONGEST_QUEUE), now, AT_ONCE));
  }

  private EligibilityCheck found(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  private AuditNote note(EligibilityCheck check) {
    return audit.note(AuditSubject.ELIGIBILITY_CHECK, check.id(), check.practiceId());
  }

  private static RuntimeException answeredJustNow() {
    return Problems.refusal(
        HttpStatus.CONFLICT,
        "answered-meanwhile",
        "The answer has just come. Load the page again.");
  }
}
