package io.claimbuoy.edi.adapter.in.web;

import io.claimbuoy.edi.adapter.in.web.generated.DiscardReason;
import io.claimbuoy.edi.adapter.in.web.generated.ReleaseReason;
import io.claimbuoy.edi.adapter.in.web.generated.Remittance;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceAdjustment;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceClaim;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceClaimPage;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceDetail;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceIssue;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceIssueCode;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceLine;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceOwner;
import io.claimbuoy.edi.adapter.in.web.generated.RemittancePage;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceProviderAdjustment;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceState;
import io.claimbuoy.edi.adapter.in.web.generated.RemittanceTwin;
import io.claimbuoy.edi.adapter.in.web.generated.RemittancesApi;
import io.claimbuoy.edi.application.RemitStore.Filter;
import io.claimbuoy.edi.application.RemitStore.ShownClaim;
import io.claimbuoy.edi.application.Remittances;
import io.claimbuoy.edi.domain.Remittance.Detail;
import io.claimbuoy.edi.domain.Remittance.State;
import io.claimbuoy.edi.domain.Remittance.Twin;
import io.claimbuoy.edi.domain.RemittanceClaim.Adjustment;
import io.claimbuoy.edi.domain.RemittanceClaim.Issue;
import io.claimbuoy.edi.domain.RemittanceClaim.Line;
import io.claimbuoy.platform.web.Page;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RemittanceController implements RemittancesApi {

  private final Remittances remittances;

  RemittanceController(Remittances remittances) {
    this.remittances = remittances;
  }

  @Override
  public ResponseEntity<RemittancePage> listRemittances(
      Integer limit,
      String cursor,
      RemittanceState state,
      UUID payerId,
      String trace,
      Long totalCents) {
    Page<io.claimbuoy.edi.domain.Remittance> page =
        remittances.page(
            new Filter(
                state == null ? null : State.valueOf(state.name()), payerId, trace, totalCents),
            cursor,
            limit);
    return ResponseEntity.ok(
        new RemittancePage(page.items().stream().map(RemittanceController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<RemittanceDetail> getRemittance(UUID id) {
    return ResponseEntity.ok(shown(remittances.get(id)));
  }

  @Override
  public ResponseEntity<RemittanceClaimPage> listRemittanceClaims(
      UUID id, Integer limit, String cursor) {
    Page<ShownClaim> page = remittances.claims(id, cursor, limit);
    return ResponseEntity.ok(
        new RemittanceClaimPage(page.items().stream().map(RemittanceController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<RemittanceTwin> getRemittanceTwin(UUID id) {
    Twin twin = remittances.twin(id);
    return ResponseEntity.ok(new RemittanceTwin(shown(twin.remittance()), twin.sameClaims()));
  }

  @Override
  public ResponseEntity<RemittanceDetail> releaseRemittance(UUID id, ReleaseReason because) {
    return ResponseEntity.ok(shown(remittances.release(id, because.getReason())));
  }

  @Override
  public ResponseEntity<RemittanceDetail> discardRemittance(UUID id, DiscardReason because) {
    return ResponseEntity.ok(shown(remittances.discard(id, because.getReason())));
  }

  @Override
  public ResponseEntity<RemittanceDetail> assignRemittance(UUID id, RemittanceOwner owner) {
    return ResponseEntity.ok(
        shown(
            remittances.assign(id, owner.getPracticeId(), owner.getPayerId(), owner.getReason())));
  }

  private static RemittanceDetail shown(Detail detail) {
    return new RemittanceDetail(
        shown(detail.remittance()),
        detail.providerAdjustments().stream()
            .map(
                entry ->
                    new RemittanceProviderAdjustment(
                            entry.id(),
                            entry.reason(),
                            entry.fiscalPeriodEnd(),
                            entry.amountCents())
                        .reference(entry.reference()))
            .toList(),
        detail.issues().stream()
            .map(
                issue ->
                    shown(
                        new Issue(
                            issue.code().name(), issue.line(), issue.expected(), issue.found())))
            .toList());
  }

  private static Remittance shown(io.claimbuoy.edi.domain.Remittance one) {
    return new Remittance(
            one.id(),
            one.rawFileId(),
            one.payerName(),
            one.payerCode(),
            one.payeeName(),
            one.payeeNpi(),
            one.trace(),
            one.paymentDate(),
            one.method(),
            one.totalCents(),
            one.claimsCents(),
            one.providerCents(),
            one.claimCount(),
            one.heldCount(),
            RemittanceState.valueOf(one.state().name()),
            one.receivedAt(),
            one.stateAt())
        .practiceId(one.practiceId())
        .payerId(one.payerId())
        .reason(one.reason() == null ? null : RemittanceIssueCode.valueOf(one.reason().name()))
        .twinId(one.twinId());
  }

  private static RemittanceClaim shown(ShownClaim shown) {
    io.claimbuoy.edi.domain.RemittanceClaim claim = shown.claim();
    return new RemittanceClaim(
            claim.position(),
            claim.pcn(),
            claim.status(),
            claim.chargeCents(),
            claim.paidCents(),
            claim.patientCents(),
            claim.held(),
            claim.issues().stream().map(RemittanceController::shown).toList(),
            adjustments(claim.adjustments()),
            claim.lines().stream().map(RemittanceController::shown).toList())
        .payerClaimNumber(claim.payerClaimNumber())
        .patientName(shown.patientName())
        .serviceFrom(claim.serviceFrom());
  }

  private static RemittanceIssue shown(Issue issue) {
    return new RemittanceIssue(RemittanceIssueCode.valueOf(issue.code()))
        .line(issue.line())
        .expectedCents(issue.expectedCents())
        .foundCents(issue.foundCents());
  }

  private static RemittanceLine shown(Line line) {
    return new RemittanceLine(
            line.lineNumber(),
            line.code(),
            line.modifiers(),
            line.chargeCents(),
            line.paidCents(),
            line.remarks(),
            adjustments(line.adjustments()))
        .serviceDate(line.serviceDate())
        .units(line.units());
  }

  private static List<RemittanceAdjustment> adjustments(List<Adjustment> entries) {
    return entries.stream()
        .map(
            entry ->
                new RemittanceAdjustment(entry.group(), entry.reason(), entry.amountCents())
                    .quantity(entry.quantity()))
        .toList();
  }
}
