package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.AskedPerson;
import io.claimbuoy.billing.adapter.in.web.generated.BadRow;
import io.claimbuoy.billing.adapter.in.web.generated.CoverageHead;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilityApi;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilityAsk;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilityBenefit;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilityCheck;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilityCheckPage;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilityQuestion;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilitySource;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilityState;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilityTrouble;
import io.claimbuoy.billing.adapter.in.web.generated.EligibilityWords;
import io.claimbuoy.billing.adapter.in.web.generated.NewPlannedVisit;
import io.claimbuoy.billing.adapter.in.web.generated.PlannedVisit;
import io.claimbuoy.billing.adapter.in.web.generated.PlannedVisitHead;
import io.claimbuoy.billing.adapter.in.web.generated.PlannedVisitPage;
import io.claimbuoy.billing.adapter.in.web.generated.PlannedVisitsLoaded;
import io.claimbuoy.billing.adapter.in.web.generated.SexCode;
import io.claimbuoy.billing.application.EligibilityChecks;
import io.claimbuoy.billing.application.PayerDesk.Question;
import io.claimbuoy.billing.application.PayerDesk.Words;
import io.claimbuoy.billing.application.PlannedVisits;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.EligibilityCheck.Findings;
import io.claimbuoy.platform.files.SentFile;
import io.claimbuoy.platform.web.Page;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class EligibilityController implements EligibilityApi {

  private final EligibilityChecks checks;
  private final PlannedVisits visits;

  EligibilityController(EligibilityChecks checks, PlannedVisits visits) {
    this.checks = checks;
    this.visits = visits;
  }

  @Override
  public ResponseEntity<EligibilityCheck> checkEligibility(UUID id, EligibilityAsk wanted) {
    io.claimbuoy.billing.domain.EligibilityCheck check =
        checks.ask(
            id,
            wanted.getServiceType(),
            wanted.getOnDate(),
            Boolean.TRUE.equals(wanted.getAgain()));
    return ResponseEntity.status(check.state().isOpen() ? HttpStatus.ACCEPTED : HttpStatus.OK)
        .body(shown(check));
  }

  @Override
  public ResponseEntity<EligibilityCheckPage> listEligibilityChecks(
      UUID id, Integer limit, String cursor) {
    Page<io.claimbuoy.billing.domain.EligibilityCheck> page = checks.ofCoverage(id, limit, cursor);
    return ResponseEntity.ok(
        new EligibilityCheckPage(page.items().stream().map(EligibilityController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<EligibilityCheck> getEligibilityCheck(UUID id) {
    return ResponseEntity.ok(shown(checks.view(id)));
  }

  @Override
  public ResponseEntity<EligibilityWords> getEligibilityWords(UUID id) {
    Words words = checks.words(id);
    return ResponseEntity.ok(new EligibilityWords(words.memberId(), words.texts()));
  }

  @Override
  public ResponseEntity<CoverageHead> applyEligibility(UUID id) {
    Coverage changed = checks.apply(id);
    return ResponseEntity.ok(new CoverageHead(changed.id(), changed.version()));
  }

  @Override
  public ResponseEntity<EligibilityQuestion> getEligibilityQuestion(UUID id, UUID tenant) {
    Question question = checks.question(id);
    return ResponseEntity.ok(
        new EligibilityQuestion(
                question.check().id(),
                question.check().practiceId(),
                question.check().trace(),
                question.payer().id(),
                question.payer().name(),
                question.payer().electronicId(),
                question.practice().name(),
                question.practice().npi(),
                question.coverage().terms().memberId(),
                asked(question.subscriber()),
                question.check().serviceType(),
                question.check().onDate())
            .patient(asked(question.dependent())));
  }

  @Override
  public ResponseEntity<PlannedVisitPage> listPlannedVisits(
      UUID practiceId, LocalDate date, Integer limit, String cursor) {
    Page<io.claimbuoy.billing.domain.PlannedVisit> page =
        visits.on(practiceId, date, limit, cursor);
    return ResponseEntity.ok(
        new PlannedVisitPage(page.items().stream().map(EligibilityController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<PlannedVisitHead> planVisit(String idempotencyKey, NewPlannedVisit wanted) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(new PlannedVisitHead(visits.add(wanted.getCoverageId(), wanted.getVisitDate())));
  }

  @Override
  public ResponseEntity<Void> removePlannedVisit(UUID id) {
    visits.remove(id);
    return ResponseEntity.noContent().build();
  }

  @Override
  public ResponseEntity<PlannedVisitsLoaded> loadPlannedVisits(InputStreamResource body) {
    PlannedVisits.Loaded loaded = SentFile.read(body, visits::load);
    return ResponseEntity.ok(
        new PlannedVisitsLoaded(
            loaded.rows(),
            loaded.planned(),
            loaded.known(),
            loaded.refused(),
            loaded.bad().stream().map(row -> new BadRow(row.detail()).line(row.line())).toList()));
  }

  private static PlannedVisit shown(io.claimbuoy.billing.domain.PlannedVisit visit) {
    return new PlannedVisit(
            visit.id(),
            visit.patientId(),
            visit.patientNumber(),
            visit.name().first(),
            visit.name().last(),
            visit.coverageId(),
            visit.payerName(),
            visit.visitDate())
        .check(visit.check() == null ? null : shown(visit.check()));
  }

  static AskedPerson asked(Coverage.Subscriber person) {
    return person == null
        ? null
        : new AskedPerson(
            person.name().first(),
            person.name().last(),
            person.birthDate(),
            SexCode.valueOf(person.sex().name()));
  }

  private static EligibilityCheck shown(io.claimbuoy.billing.domain.EligibilityCheck check) {
    Findings said = check.findings();
    EligibilityCheck shown =
        new EligibilityCheck(
                check.id(),
                check.coverageId(),
                check.coverageVersion(),
                check.serviceType(),
                check.onDate(),
                EligibilityState.valueOf(said.state().name()),
                EligibilitySource.valueOf(check.source().name()),
                check.requestedAt(),
                said.otherMember(),
                said.texts(),
                said.refusals(),
                said.benefits().stream().map(EligibilityController::shown).toList())
            .copayCents(said.copayCents())
            .coinsurance(said.coinsurance())
            .deductibleTotalCents(said.deductibleTotalCents())
            .deductibleLeftCents(said.deductibleLeftCents())
            .endedOn(said.endedOn());
    if (check.answeredAt() != null) {
      shown.answeredAt(check.answeredAt());
    }
    if (said.trouble() != null) {
      shown.trouble(EligibilityTrouble.valueOf(said.trouble().name()));
    }
    return shown;
  }

  private static EligibilityBenefit shown(
      io.claimbuoy.billing.domain.EligibilityCheck.Benefit benefit) {
    return new EligibilityBenefit(
            benefit.kind(),
            benefit.covered(),
            benefit.serviceTypes(),
            benefit.period(),
            benefit.inNetwork(),
            benefit.procedure())
        .cents(benefit.cents())
        .share(benefit.share());
  }
}
