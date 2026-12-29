package io.claimbuoy.ledger.adapter.in.web;

import io.claimbuoy.ledger.adapter.in.web.generated.ClaimCandidate;
import io.claimbuoy.ledger.adapter.in.web.generated.ClaimCandidates;
import io.claimbuoy.ledger.adapter.in.web.generated.ExceptionGroup;
import io.claimbuoy.ledger.adapter.in.web.generated.FileAdjustment;
import io.claimbuoy.ledger.adapter.in.web.generated.FileClaim;
import io.claimbuoy.ledger.adapter.in.web.generated.FileLine;
import io.claimbuoy.ledger.adapter.in.web.generated.LineParts;
import io.claimbuoy.ledger.adapter.in.web.generated.OriginalChoice;
import io.claimbuoy.ledger.adapter.in.web.generated.OriginalChoices;
import io.claimbuoy.ledger.adapter.in.web.generated.OwnClaim;
import io.claimbuoy.ledger.adapter.in.web.generated.OwnLine;
import io.claimbuoy.ledger.adapter.in.web.generated.PostingException;
import io.claimbuoy.ledger.adapter.in.web.generated.PostingExceptionDetail;
import io.claimbuoy.ledger.adapter.in.web.generated.PostingExceptionPage;
import io.claimbuoy.ledger.adapter.in.web.generated.PostingExceptionsApi;
import io.claimbuoy.ledger.adapter.in.web.generated.PostingReason;
import io.claimbuoy.ledger.adapter.in.web.generated.PostingSolution;
import io.claimbuoy.ledger.adapter.in.web.generated.SolveAction;
import io.claimbuoy.ledger.adapter.in.web.generated.SolveLine;
import io.claimbuoy.ledger.adapter.in.web.generated.SolveRequest;
import io.claimbuoy.ledger.application.ApprovalStore.Request;
import io.claimbuoy.ledger.application.Approvals;
import io.claimbuoy.ledger.application.ExceptionStore.Row;
import io.claimbuoy.ledger.application.ExceptionStore.Wanted;
import io.claimbuoy.ledger.application.PostingExceptions;
import io.claimbuoy.ledger.application.PostingExceptions.Ask;
import io.claimbuoy.ledger.application.PostingExceptions.LineChoice;
import io.claimbuoy.ledger.application.PostingExceptions.Listed;
import io.claimbuoy.ledger.application.PostingExceptions.Shown;
import io.claimbuoy.ledger.domain.posting.ByHand.Typed;
import io.claimbuoy.ledger.domain.posting.OurClaim;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import io.claimbuoy.ledger.domain.posting.Reason;
import io.claimbuoy.ledger.domain.posting.WayOut;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PostingExceptionController implements PostingExceptionsApi {

  private final PostingExceptions exceptions;
  private final Approvals approvals;
  private final Clock clock;

  PostingExceptionController(PostingExceptions exceptions, Approvals approvals, Clock clock) {
    this.exceptions = exceptions;
    this.approvals = approvals;
    this.clock = clock;
  }

  @Override
  public ResponseEntity<PostingExceptionPage> listPostingExceptions(
      UUID practiceId, PostingReason reason, UUID remittanceId, Integer limit, String cursor) {
    Listed listed =
        exceptions.page(
            new Wanted(
                practiceId, reason == null ? null : Reason.valueOf(reason.name()), remittanceId),
            limit,
            cursor);
    return ResponseEntity.ok(
        new PostingExceptionPage(
                listed.groups().stream()
                    .map(
                        one ->
                            new ExceptionGroup(
                                PostingReason.valueOf(one.reason().name()),
                                one.count(),
                                one.cents(),
                                one.oldest()))
                    .toList(),
                listed.page().items().stream().map(this::shown).toList())
            .next(listed.page().next()));
  }

  @Override
  public ResponseEntity<PostingExceptionDetail> getPostingException(UUID id) {
    return ResponseEntity.ok(detail(id));
  }

  @Override
  public ResponseEntity<ClaimCandidates> listClaimCandidates(UUID id, String number) {
    return ResponseEntity.ok(
        new ClaimCandidates(
            exceptions.candidates(id, number).stream()
                .map(
                    one ->
                        new ClaimCandidate(
                                one.id(), one.patientNumber(), one.chargeCents(), one.openCents())
                            .number(one.number())
                            .serviceDate(one.serviceDate()))
                .toList()));
  }

  @Override
  public ResponseEntity<OriginalChoices> listOriginals(UUID id) {
    return ResponseEntity.ok(
        new OriginalChoices(
            exceptions.originals(id).stream()
                .map(
                    one ->
                        new OriginalChoice(
                            one.id(), one.trace(), one.paidOn(), one.paidCents(), one.isParked()))
                .toList()));
  }

  @Override
  public ResponseEntity<PostingExceptionDetail> solvePostingException(UUID id, SolveRequest asked) {
    Optional<Request> request =
        approvals.solve(
            id,
            new Ask(
                asked.getAction() == null ? null : WayOut.valueOf(asked.getAction().name()),
                asked.getClaimId(),
                asked.getOriginalId(),
                Objects.requireNonNullElse(asked.getLines(), List.<SolveLine>of()).stream()
                    .map(PostingExceptionController::choice)
                    .toList(),
                asked.getNote()));
    return ResponseEntity.status(request.isPresent() ? HttpStatus.ACCEPTED : HttpStatus.OK)
        .body(detail(id));
  }

  private static LineChoice choice(SolveLine line) {
    return line == null
        ? new LineChoice(null, null, new Typed(null, 0, 0, 0, 0))
        : new LineChoice(
            line.getClaimLineId(),
            line.getFileLine(),
            new Typed(
                line.getClaimLineId(),
                cents(line.getPaidCents()),
                cents(line.getContractCents()),
                cents(line.getGovernmentCents()),
                cents(line.getPatientCents())));
  }

  private static long cents(Long typed) {
    return typed == null ? 0 : typed;
  }

  private PostingExceptionDetail detail(UUID id) {
    Shown shown = exceptions.view(id);
    return new PostingExceptionDetail(
            shown(shown.known().row()),
            shown.ways().stream().sorted().map(way -> SolveAction.valueOf(way.name())).toList())
        .request(
            approvals
                .waiting(id)
                .map(request -> ApprovalController.shown(request, approvals))
                .orElse(null))
        .file(shown.known().claim() == null ? null : file(shown.known().claim().claim()))
        .claim(shown.claim() == null ? null : own(shown.claim(), shown.figures()));
  }

  private PostingException shown(Row row) {
    Instant until =
        row.reason() == Reason.CLAIM_NOT_FOUND && !row.isSolved()
            ? row.createdAt().plus(PostingExceptions.PATIENCE)
            : null;
    return new PostingException(
            row.id(),
            row.practice(),
            row.remittance(),
            PostingReason.valueOf(row.reason().name()),
            row.codes(),
            row.cents(),
            row.isSolved() ? PostingException.StateEnum.SOLVED : PostingException.StateEnum.OPEN,
            row.createdAt(),
            row.trace(),
            row.paymentDate())
        .number(row.number())
        .payerName(row.payerName())
        .retriedUntil(until == null || until.isBefore(clock.instant()) ? null : until)
        .solution(row.solution() == null ? null : PostingSolution.fromValue(row.solution()))
        .solvedAt(row.solvedAt());
  }

  private static FileClaim file(PaidClaim claim) {
    return new FileClaim(
            claim.pcn(),
            claim.status(),
            claim.chargeCents(),
            claim.paidCents(),
            adjustments(claim.adjustments()),
            claim.lines().stream().map(PostingExceptionController::line).toList())
        .payerClaimNumber(claim.payerClaimNumber());
  }

  private static FileLine line(PaidLine line) {
    return new FileLine(
        line.lineNumber(),
        line.code(),
        line.modifiers(),
        line.chargeCents(),
        line.paidCents(),
        adjustments(line.adjustments()));
  }

  private static List<FileAdjustment> adjustments(List<Adjustment> all) {
    return all.stream()
        .map(one -> new FileAdjustment(one.group(), one.reason(), one.amountCents()))
        .toList();
  }

  private static OwnClaim own(OurClaim claim, List<Typed> figures) {
    Map<UUID, Typed> byLine =
        figures.stream().collect(Collectors.toMap(Typed::line, Function.identity()));
    return new OwnClaim(
        claim.id(),
        claim.encounter(),
        claim.lines().stream().map(line -> own(line, byLine.get(line.id()))).toList());
  }

  private static OwnLine own(OurLine line, Typed figure) {
    return new OwnLine(
            line.id(),
            line.no(),
            line.code(),
            line.modifiers(),
            line.chargeCents(),
            line.openCents(),
            line.decided())
        .serviceDate(line.serviceDate())
        .file(
            figure == null
                ? null
                : new LineParts(
                    figure.paidCents(),
                    figure.contractCents(),
                    figure.governmentCents(),
                    figure.patientCents()));
  }
}
