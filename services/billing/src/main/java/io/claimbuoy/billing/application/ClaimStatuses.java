package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimAnswers.Status;
import io.claimbuoy.billing.application.ClaimStore.Head;
import io.claimbuoy.billing.application.ClaimStore.Task;
import io.claimbuoy.billing.application.PayerDesk.Silent;
import io.claimbuoy.billing.application.StatusDesk.Findings;
import io.claimbuoy.billing.application.StatusInquiryStore.Outcome;
import io.claimbuoy.billing.application.StatusInquiryStore.Question;
import io.claimbuoy.billing.domain.claim.StatusInquiry;
import io.claimbuoy.billing.domain.claim.StatusInquiry.Report;
import io.claimbuoy.billing.domain.claim.StatusInquiry.State;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

public class ClaimStatuses {

  private record Begun(StatusInquiry inquiry, boolean isNew) {}

  private static final Duration LONGEST_CALL = Duration.ofMinutes(1);
  private static final Duration LONGEST_QUEUE = Duration.ofHours(1);
  private static final int AT_ONCE = 500;
  private static final int MOST_SHOWN = 50;

  private final StatusInquiryStore store;
  private final ClaimStore claims;
  private final CodeSetStore codes;
  private final StatusDesk desk;
  private final Audit audit;
  private final Clock clock;
  private final TransactionTemplate transaction;

  public ClaimStatuses(
      StatusInquiryStore store,
      ClaimStore claims,
      CodeSetStore codes,
      StatusDesk desk,
      Audit audit,
      Clock clock,
      TransactionTemplate transaction) {
    this.store = store;
    this.claims = claims;
    this.codes = codes;
    this.desk = desk;
    this.audit = audit;
    this.clock = clock;
    this.transaction = transaction;
  }

  @Audited(AuditAction.CLAIM_STATUS_ASKED)
  public StatusInquiry ask(UUID claim) {
    Begun begun = transaction.execute(status -> begin(claim));
    if (!begun.isNew()) {
      return begun.inquiry();
    }
    UUID id = begun.inquiry().id();
    try {
      Findings found = desk.ask(begun.inquiry());
      return transaction.execute(
          status ->
              begun
                  .inquiry()
                  .answered(understood(Map.of(id, found)).getFirst().report(), clock.instant()));
    } catch (Silent silent) {
      return transaction.execute(status -> queued(id));
    }
  }

  private Begun begin(UUID claim) {
    Head known = claims.find(claim).orElseThrow(Problems::notFound);
    audit.note(AuditSubject.CLAIM, claim, known.practice());
    return store
        .open(claim, clock.instant())
        .map(inquiry -> new Begun(inquiry, true))
        .orElseGet(
            () ->
                new Begun(store.alreadyOpen(claim).orElseThrow(ClaimStatuses::notAtPayer), false));
  }

  private static RuntimeException notAtPayer() {
    return Problems.refusal(
        HttpStatus.CONFLICT,
        "not-at-payer",
        "The last try of this claim is not on its way to the payer, so there is nothing to ask.");
  }

  private StatusInquiry queued(UUID id) {
    desk.askLater(store.queue(id, clock.instant()).stream().toList());
    return store.find(id).orElseThrow();
  }

  @Audited(AuditAction.CLAIM_VIEWED)
  @Transactional(readOnly = true)
  public List<StatusInquiry> ofClaim(UUID claim) {
    Head known = claims.find(claim).orElseThrow(Problems::notFound);
    audit.note(AuditSubject.CLAIM, claim, known.practice());
    return store.ofClaim(claim, MOST_SHOWN);
  }

  @NotAudited(because = "the person who asked is on record")
  @Transactional(readOnly = true)
  public Question question(UUID id) {
    return store.question(id).orElseThrow(Problems::notFound);
  }

  @NotAudited(because = "it repeats what the exchange says")
  @Transactional
  public void answered(Map<UUID, Findings> answers) {
    store.answer(understood(answers), clock.instant());
  }

  @NotAudited(because = "the clock did it, nobody asked")
  @Transactional
  public void followUp() {
    Instant now = clock.instant();
    store.giveUp(now.minus(EligibilityChecks.LONGEST_WAIT), now);
    desk.askLater(
        store.queueSilentOnes(now.minus(LONGEST_CALL), now.minus(LONGEST_QUEUE), now, AT_ONCE));
  }

  private List<Outcome> understood(Map<UUID, Findings> answers) {
    StatusCodes known =
        StatusCodes.of(
            codes,
            answers.values().stream().flatMap(one -> one.statuses().stream()),
            LocalDate.ofInstant(clock.instant(), clock.getZone()));
    return answers.entrySet().stream()
        .map(one -> understood(one.getKey(), one.getValue(), known))
        .toList();
  }

  private static Outcome understood(UUID id, Findings found, StatusCodes known) {
    return switch (found.state()) {
      case FAILED -> outcome(id, found, Report.failed(found.trouble()), null, null);
      case UNCLEAR ->
          outcome(
              id,
              found,
              new Report(State.UNCLEAR, null, "The answer could not be read.", null, null),
              null,
              null);
      case ANSWERED -> {
        List<String> categories = found.statuses().stream().map(Status::category).toList();
        State state = State.of(categories, known.roles());
        String words = known.words(found.statuses());
        Report report =
            new Report(
                state,
                null,
                words,
                found.date(),
                state == State.FINALIZED ? found.paidCents() : null);
        List<String> unknown =
            categories.stream().filter(one -> !known.roles().containsKey(one)).distinct().toList();
        if (state == State.NOT_FOUND) {
          yield outcome(
              id,
              found,
              report,
              Task.NOT_FOUND_AT_PAYER,
              StatusCodes.task("The payer says that it does not have this claim. " + words));
        }
        yield unknown.isEmpty()
            ? outcome(id, found, report, null, null)
            : outcome(id, found, report, Task.UNKNOWN_CATEGORY, StatusCodes.unknown(unknown));
      }
    };
  }

  private static Outcome outcome(
      UUID id, Findings found, Report report, Task task, String taskReason) {
    boolean isKnown = report.state() == State.IN_PROCESS || report.state() == State.FINALIZED;
    return new Outcome(
        id,
        report,
        found.statuses(),
        isKnown ? found.payerClaimNumber() : null,
        isKnown,
        task,
        taskReason);
  }
}
