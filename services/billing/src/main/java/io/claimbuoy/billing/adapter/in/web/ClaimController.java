package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.Claim;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimBatch;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimBatchState;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimCorrection;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimDeadline;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimEvent;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimLine;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimPage;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimReject;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimRejectGroup;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimRejectStage;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimRejects;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimRow;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimState;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimSubmission;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimTask;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimTaskNote;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimView;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimVoidReason;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimsApi;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimsSent;
import io.claimbuoy.billing.adapter.in.web.generated.ClaimsToSend;
import io.claimbuoy.billing.adapter.in.web.generated.DeadlineKind;
import io.claimbuoy.billing.adapter.in.web.generated.DeadlinePage;
import io.claimbuoy.billing.adapter.in.web.generated.DeadlineRow;
import io.claimbuoy.billing.adapter.in.web.generated.DeadlineState;
import io.claimbuoy.billing.adapter.in.web.generated.SubmissionState;
import io.claimbuoy.billing.application.ClaimStore;
import io.claimbuoy.billing.application.ClaimStore.Batch;
import io.claimbuoy.billing.application.ClaimStore.Detail;
import io.claimbuoy.billing.application.ClaimStore.Due;
import io.claimbuoy.billing.application.ClaimStore.Filter;
import io.claimbuoy.billing.application.ClaimStore.Shown;
import io.claimbuoy.billing.application.Claims;
import io.claimbuoy.billing.application.Submissions;
import io.claimbuoy.billing.domain.claim.Deadline;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Page;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ClaimController implements ClaimsApi {

  private final Claims claims;
  private final Submissions submissions;

  ClaimController(Claims claims, Submissions submissions) {
    this.claims = claims;
    this.submissions = submissions;
  }

  @Override
  public ResponseEntity<ClaimPage> listClaims(
      UUID practiceId,
      ClaimView view,
      UUID payerId,
      String rejectCode,
      Integer limit,
      String cursor) {
    Page<Shown> page =
        claims.page(
            new Filter(
                view == null ? ClaimStore.View.ALL : ClaimStore.View.valueOf(view.name()),
                practiceId,
                payerId,
                rejectCode),
            limit,
            cursor);
    return ResponseEntity.ok(
        new ClaimPage(page.items().stream().map(ClaimController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<ClaimRejects> listClaimRejects(UUID practiceId, UUID payerId) {
    return ResponseEntity.ok(
        new ClaimRejects(
            claims.rejectGroups(practiceId, payerId).stream()
                .map(
                    one ->
                        new ClaimRejectGroup(
                            ClaimRejectStage.valueOf(one.stage().name()),
                            one.code(),
                            one.reason(),
                            one.claims(),
                            one.chargeCents()))
                .toList()));
  }

  @Override
  public ResponseEntity<Claim> getClaim(UUID id) {
    return answer(claims.view(id));
  }

  @Override
  public ResponseEntity<Claim> scrubClaim(UUID id) {
    claims.check(id);
    return answer(claims.view(id));
  }

  private static ResponseEntity<Claim> answer(Detail claim) {
    return ResponseEntity.ok().eTag(EntityTags.of(claim.version())).body(shown(claim));
  }

  @Override
  public ResponseEntity<ClaimBatch> correctClaim(
      UUID id, String idempotencyKey, ClaimCorrection wanted, String ifMatch) {
    return ResponseEntity.accepted()
        .body(
            shown(
                submissions.correct(
                    id,
                    ifMatch,
                    wanted.getReason(),
                    Boolean.TRUE.equals(wanted.getPayerAskedForNewClaim()))));
  }

  @Override
  public ResponseEntity<ClaimBatch> voidClaim(
      UUID id, String idempotencyKey, ClaimVoidReason why, String ifMatch) {
    return ResponseEntity.accepted()
        .body(shown(submissions.makeVoid(id, ifMatch, why.getReason())));
  }

  @Override
  public ResponseEntity<Void> closeClaimTask(UUID id, ClaimTaskNote wanted, String ifMatch) {
    submissions.closeTask(id, ifMatch, wanted.getNote());
    return ResponseEntity.noContent().build();
  }

  @Override
  public ResponseEntity<ClaimsSent> sendClaims(String idempotencyKey, ClaimsToSend wanted) {
    Submissions.Sent sent =
        submissions.send(
            wanted.getPracticeId(),
            wanted.getClaimIds(),
            Boolean.TRUE.equals(wanted.getAllReady()),
            wanted.getPayerId());
    return ResponseEntity.accepted()
        .body(
            new ClaimsSent(
                sent.batches().stream().map(ClaimController::shown).toList(), sent.skipped()));
  }

  @Override
  public ResponseEntity<ClaimBatch> getClaimBatch(UUID id) {
    return ResponseEntity.ok(shown(claims.batch(id)));
  }

  @Override
  public ResponseEntity<DeadlinePage> listDeadlines(
      UUID practiceId, DeadlineState state, LocalDate before, Integer limit, String cursor) {
    Page<Due> page =
        claims.deadlines(
            practiceId,
            state == null ? null : Deadline.State.valueOf(state.name()),
            before,
            limit,
            cursor);
    return ResponseEntity.ok(
        new DeadlinePage(page.items().stream().map(ClaimController::shown).toList())
            .next(page.next()));
  }

  private static DeadlineRow shown(Due due) {
    return new DeadlineRow(
        due.id(),
        DeadlineKind.valueOf(due.kind().name()),
        due.due(),
        DeadlineState.valueOf(due.state().name()),
        due.claim(),
        ClaimState.valueOf(due.claimState().name()),
        due.serviceDate(),
        due.payer(),
        due.chargeCents());
  }

  private static ClaimBatch shown(Batch batch) {
    return new ClaimBatch(
            batch.id(),
            batch.practice(),
            batch.payer(),
            batch.payerName(),
            ClaimBatchState.valueOf(batch.state().name()),
            batch.stateAt(),
            batch.claims(),
            batch.at(),
            batch.count(io.claimbuoy.billing.domain.claim.SubmissionState.QUEUED),
            batch.count(io.claimbuoy.billing.domain.claim.SubmissionState.SUBMITTED),
            batch.count(io.claimbuoy.billing.domain.claim.SubmissionState.OMITTED),
            batch.count(io.claimbuoy.billing.domain.claim.SubmissionState.ACCEPTED)
                + batch.count(io.claimbuoy.billing.domain.claim.SubmissionState.ACCEPTED_BY_PAYER),
            batch.count(io.claimbuoy.billing.domain.claim.SubmissionState.REJECTED))
        .code(batch.code())
        .readableAt(batch.readableAt())
        .sentAt(batch.sentAt());
  }

  private static ClaimRow shown(Shown one) {
    return new ClaimRow(
            one.id(),
            ClaimState.valueOf(one.state().name()),
            one.stateAt(),
            one.serviceDate(),
            one.encounter(),
            one.patient(),
            one.patientNumber(),
            one.name().first(),
            one.name().last(),
            one.payer(),
            one.chargeCents())
        .expectedCents(one.expectedCents())
        .dueOn(one.due())
        .deadline(one.deadline() == null ? null : DeadlineState.valueOf(one.deadline().name()))
        .task(one.task() == null ? null : ClaimTask.valueOf(one.task().name()))
        .reject(shown(one.reject()));
  }

  private static ClaimReject shown(ClaimStore.Reject one) {
    return one == null
        ? null
        : new ClaimReject(ClaimRejectStage.valueOf(one.stage().name()), one.codes(), one.reason());
  }

  private static Claim shown(Detail claim) {
    return new Claim(
            shown(claim.shown()),
            claim.version(),
            claim.practice(),
            claim.coverage(),
            claim.payer(),
            claim.lines().stream().map(ClaimController::shown).toList(),
            claim.submissions().stream().map(ClaimController::shown).toList(),
            claim.events().stream().map(ClaimController::shown).toList(),
            claim.deadlines().stream().map(ClaimController::shown).toList(),
            claim.isChangedSince())
        .payerClaimNumber(claim.payerNumber())
        .cleanFirstPass(claim.isCleanFirstPass())
        .taskReason(claim.taskReason());
  }

  private static ClaimLine shown(ClaimStore.Line line) {
    return new ClaimLine(
        line.id(),
        line.chargeLine(),
        line.no(),
        line.code(),
        line.modifiers(),
        line.units(),
        line.chargeCents(),
        ContractController.shown(line.price()));
  }

  private static ClaimSubmission shown(ClaimStore.Submission one) {
    return new ClaimSubmission(
        one.id(),
        one.batch(),
        one.seq(),
        one.pcn(),
        ClaimSubmission.FrequencyEnum.fromValue(one.frequency()),
        SubmissionState.valueOf(one.state().name()),
        one.at());
  }

  private static ClaimEvent shown(ClaimStore.Entry one) {
    return new ClaimEvent(one.at(), one.kind())
        .from(one.from() == null ? null : ClaimState.valueOf(one.from().name()))
        .to(one.to() == null ? null : ClaimState.valueOf(one.to().name()))
        .submissionId(one.submission())
        .reason(one.detail().get("reason"));
  }

  private static ClaimDeadline shown(ClaimStore.Limit one) {
    return new ClaimDeadline(
            DeadlineKind.valueOf(one.kind().name()),
            one.due(),
            DeadlineState.valueOf(one.state().name()),
            one.basis().from(),
            ClaimDeadline.UnitEnum.valueOf(one.basis().unit().name()),
            one.basis().value())
        .metOn(one.metOn());
  }
}
