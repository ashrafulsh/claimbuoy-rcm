package io.claimbuoy.ledger.adapter.in.web;

import io.claimbuoy.ledger.adapter.in.web.generated.ApprovalKind;
import io.claimbuoy.ledger.adapter.in.web.generated.ApprovalPage;
import io.claimbuoy.ledger.adapter.in.web.generated.ApprovalRequest;
import io.claimbuoy.ledger.adapter.in.web.generated.ApprovalState;
import io.claimbuoy.ledger.adapter.in.web.generated.ApprovalsApi;
import io.claimbuoy.ledger.adapter.in.web.generated.ApproveNote;
import io.claimbuoy.ledger.adapter.in.web.generated.Note;
import io.claimbuoy.ledger.application.ApprovalStore.Request;
import io.claimbuoy.ledger.application.ApprovalStore.State;
import io.claimbuoy.ledger.application.Approvals;
import io.claimbuoy.platform.web.Caller;
import io.claimbuoy.platform.web.Page;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ApprovalController implements ApprovalsApi {

  private final Approvals approvals;

  ApprovalController(Approvals approvals) {
    this.approvals = approvals;
  }

  @Override
  public ResponseEntity<ApprovalPage> listApprovals(
      UUID practiceId, ApprovalState state, Integer limit, String cursor) {
    Page<Request> page =
        approvals.page(
            practiceId, state == null ? State.OPEN : State.valueOf(state.name()), limit, cursor);
    return ResponseEntity.ok(
        new ApprovalPage(page.items().stream().map(one -> shown(one, approvals)).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<ApprovalRequest> approveRequest(UUID id, ApproveNote note) {
    return ResponseEntity.ok(
        shown(approvals.approve(id, note.getNote(), Caller.current().roles()), approvals));
  }

  @Override
  public ResponseEntity<ApprovalRequest> refuseRequest(UUID id, Note note) {
    return ResponseEntity.ok(shown(approvals.refuse(id, note.getNote()), approvals));
  }

  static ApprovalRequest shown(Request request, Approvals approvals) {
    return new ApprovalRequest(
            request.id(),
            request.practice(),
            ApprovalKind.valueOf(request.kind().name()),
            request.subject(),
            request.cents(),
            request.reason(),
            ApprovalState.valueOf(request.state().name()),
            request.requestedAt(),
            approvals.isMine(request),
            request.state() == State.OPEN && approvals.mayDecide(request, Caller.current().roles()))
        .remittanceId(request.detail().remittance())
        .trace(request.trace())
        .paymentDate(request.paymentDate())
        .payerName(request.payerName())
        .number(request.detail().number())
        .requestedBy(request.detail().askedBy())
        .decidedAt(request.decidedAt())
        .decisionNote(request.decisionNote());
  }
}
