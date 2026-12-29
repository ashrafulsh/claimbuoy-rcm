package io.claimbuoy.ledger.adapter.in.web;

import io.claimbuoy.ledger.adapter.in.web.generated.ApprovalRequest;
import io.claimbuoy.ledger.adapter.in.web.generated.ClaimPosting;
import io.claimbuoy.ledger.adapter.in.web.generated.ClaimPostingRole;
import io.claimbuoy.ledger.adapter.in.web.generated.ClaimPostingState;
import io.claimbuoy.ledger.adapter.in.web.generated.ClaimPostings;
import io.claimbuoy.ledger.adapter.in.web.generated.FileAdjustment;
import io.claimbuoy.ledger.adapter.in.web.generated.UnpostReason;
import io.claimbuoy.ledger.adapter.in.web.generated.UnpostingApi;
import io.claimbuoy.ledger.application.Approvals;
import io.claimbuoy.ledger.application.PostingReads.ClaimBlock;
import io.claimbuoy.ledger.application.PostingViews;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UnpostController implements UnpostingApi {

  private final Approvals approvals;
  private final PostingViews views;

  UnpostController(Approvals approvals, PostingViews views) {
    this.approvals = approvals;
    this.views = views;
  }

  @Override
  public ResponseEntity<ClaimPostings> listClaimPostings(UUID practiceId, UUID claimId) {
    return ResponseEntity.ok(
        new ClaimPostings(
            views.ofClaim(practiceId, claimId).stream().map(UnpostController::shown).toList()));
  }

  private static ClaimPosting shown(ClaimBlock one) {
    return new ClaimPosting(
            one.id(),
            one.remittance(),
            one.trace(),
            one.day(),
            ClaimPostingRole.valueOf(one.role().name()),
            ClaimPostingState.valueOf(one.state().name()),
            one.file().paidCents(),
            one.file()
                .all()
                .map(part -> new FileAdjustment(part.group(), part.reason(), part.amountCents()))
                .toList())
        .exceptionId(one.waitsAs());
  }

  @Override
  public ResponseEntity<ApprovalRequest> unpostClaim(UUID id, UnpostReason reason) {
    return approvals
        .unpostClaim(id, reason.getReason())
        .map(
            request -> ResponseEntity.accepted().body(ApprovalController.shown(request, approvals)))
        .orElseGet(() -> ResponseEntity.noContent().build());
  }

  @Override
  public ResponseEntity<ApprovalRequest> unpostFile(UUID id, UnpostReason reason) {
    return ResponseEntity.accepted()
        .body(ApprovalController.shown(approvals.unpostFile(id, reason.getReason()), approvals));
  }
}
