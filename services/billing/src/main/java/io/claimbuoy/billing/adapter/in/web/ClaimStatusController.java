package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.ClaimStatusApi;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimStatusInquiries;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimStatusInquiry;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimStatusQuestion;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimStatusState;
import io.claimbuoy.billing.application.ClaimContent;
import io.claimbuoy.billing.application.ClaimStatuses;
import io.claimbuoy.billing.application.StatusInquiryStore.Question;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.claim.StatusInquiry;
import io.claimbuoy.billing.domain.claim.StatusInquiry.Report;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ClaimStatusController implements ClaimStatusApi {

  private final ClaimStatuses statuses;

  ClaimStatusController(ClaimStatuses statuses) {
    this.statuses = statuses;
  }

  @Override
  public ResponseEntity<ClaimStatusInquiry> askClaimStatus(UUID id) {
    StatusInquiry inquiry = statuses.ask(id);
    return ResponseEntity.status(
            inquiry.report().state().isOpen() ? HttpStatus.ACCEPTED : HttpStatus.OK)
        .body(shown(inquiry));
  }

  @Override
  public ResponseEntity<ClaimStatusInquiries> listClaimAnswers(UUID id) {
    return ResponseEntity.ok(
        new ClaimStatusInquiries(
            statuses.ofClaim(id).stream().map(ClaimStatusController::shown).toList()));
  }

  @Override
  public ResponseEntity<ClaimStatusQuestion> getClaimStatusQuestion(UUID id, UUID tenant) {
    Question question = statuses.question(id);
    ClaimContent claim = question.content();
    List<LocalDate> days = claim.lines().stream().map(ClaimContent.Line::serviceDate).toList();
    return ResponseEntity.ok(
        new ClaimStatusQuestion(
                question.inquiry().id(),
                question.inquiry().practice(),
                question.inquiry().trace(),
                question.payer(),
                claim.coverage().payerName(),
                claim.coverage().payerId(),
                claim.biller().name(),
                claim.biller().npi(),
                question.controlNumber(),
                claim.coverage().memberId(),
                EligibilityController.asked(person(claim.subscriber())),
                claim.totalCents(),
                days.stream().min(Comparator.naturalOrder()).orElseThrow(),
                days.stream().max(Comparator.naturalOrder()).orElseThrow())
            .payerClaimNumber(question.payerClaimNumber())
            .patient(EligibilityController.asked(person(claim.patient()))));
  }

  private static Coverage.Subscriber person(ClaimContent.Person one) {
    return one == null ? null : new Coverage.Subscriber(one.name(), one.birthDate(), one.sex());
  }

  private static ClaimStatusInquiry shown(StatusInquiry inquiry) {
    Report report = inquiry.report();
    ClaimStatusInquiry shown =
        new ClaimStatusInquiry(
                inquiry.id(),
                inquiry.submission(),
                ClaimStatusState.valueOf(report.state().name()),
                ClaimStatusInquiry.SourceEnum.valueOf(inquiry.source().name()),
                inquiry.requestedAt())
            .answeredAt(inquiry.answeredAt())
            .reason(report.reason())
            .reportedOn(report.reportedOn())
            .paidCents(report.paidCents());
    if (report.trouble() != null) {
      shown.trouble(ClaimStatusInquiry.TroubleEnum.valueOf(report.trouble().name()));
    }
    return shown;
  }
}
