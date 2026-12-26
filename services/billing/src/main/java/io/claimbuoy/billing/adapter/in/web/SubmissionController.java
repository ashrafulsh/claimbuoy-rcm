package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.Relationship;
import io.claimbuoy.billing.adapter.in.web.generated.SentBiller;
import io.claimbuoy.billing.adapter.in.web.generated.SentCoverage;
import io.claimbuoy.billing.adapter.in.web.generated.SentLine;
import io.claimbuoy.billing.adapter.in.web.generated.SentPerson;
import io.claimbuoy.billing.adapter.in.web.generated.SentProvider;
import io.claimbuoy.billing.adapter.in.web.generated.SexCode;
import io.claimbuoy.billing.adapter.in.web.generated.SubmissionContent;
import io.claimbuoy.billing.adapter.in.web.generated.SubmissionContents;
import io.claimbuoy.billing.adapter.in.web.generated.SubmissionContentsAsked;
import io.claimbuoy.billing.adapter.in.web.generated.SubmissionsApi;
import io.claimbuoy.billing.application.ClaimContent;
import io.claimbuoy.billing.application.ClaimStore.Leaving;
import io.claimbuoy.billing.application.Submissions;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SubmissionController implements SubmissionsApi {

  private final Submissions submissions;

  SubmissionController(Submissions submissions) {
    this.submissions = submissions;
  }

  @Override
  public ResponseEntity<SubmissionContents> readSubmissionContents(
      UUID tenant, SubmissionContentsAsked asked) {
    Submissions.Contents found = submissions.contents(asked.getBatchId(), asked.getAfter());
    return ResponseEntity.ok(
        new SubmissionContents(
                found.practice(),
                found.submitter(),
                found.claims().stream().map(SubmissionController::shown).toList())
            .next(found.next()));
  }

  private static SubmissionContent shown(Leaving one) {
    ClaimContent claim = one.content();
    ClaimContent.Payment coverage = claim.coverage();
    return new SubmissionContent(
            one.id(),
            one.claim(),
            one.seq(),
            one.pcn(),
            SubmissionContent.FrequencyEnum.fromValue(one.frequency()),
            new SentBiller(claim.biller().name(), claim.biller().npi(), claim.biller().taxId())
                .address(PatientController.shown(claim.biller().address())),
            new SentCoverage(
                coverage.order(),
                Relationship.valueOf(coverage.relationship().name()),
                coverage.memberId(),
                coverage.filingIndicator(),
                coverage.payerId(),
                coverage.payerName()),
            shown(claim.subscriber()),
            claim.placeOfService(),
            claim.diagnoses(),
            new SentProvider(claim.rendering().lastName(), claim.rendering().npi())
                .firstName(claim.rendering().firstName())
                .taxonomy(claim.rendering().taxonomy()),
            claim.totalCents(),
            claim.lines().stream().map(SubmissionController::shown).toList())
        .payerClaimNumber(one.payerNumber())
        .patient(shown(claim.patient()))
        .authorization(claim.authorization());
  }

  private static SentPerson shown(ClaimContent.Person person) {
    return person == null
        ? null
        : new SentPerson(
                person.name().first(),
                person.name().last(),
                person.birthDate(),
                SexCode.valueOf(person.sex().name()))
            .address(PatientController.shown(person.address()));
  }

  private static SentLine shown(ClaimContent.Line line) {
    return new SentLine(
        line.id(),
        line.serviceDate(),
        line.code(),
        line.modifiers(),
        line.units(),
        line.chargeCents(),
        line.pointers());
  }
}
