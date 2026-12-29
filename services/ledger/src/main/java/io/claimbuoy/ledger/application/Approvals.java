package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.ApprovalStore.Detail;
import io.claimbuoy.ledger.application.ApprovalStore.Kind;
import io.claimbuoy.ledger.application.ApprovalStore.NewRequest;
import io.claimbuoy.ledger.application.ApprovalStore.Request;
import io.claimbuoy.ledger.application.ApprovalStore.State;
import io.claimbuoy.ledger.application.ExceptionStore.Known;
import io.claimbuoy.ledger.application.PostingExceptions.Ask;
import io.claimbuoy.ledger.application.PostingExceptions.SecondPersonMissing;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.UnpostStore.File;
import io.claimbuoy.ledger.application.Unposting.Subject;
import io.claimbuoy.ledger.domain.posting.WayOut;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Caller;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Permissions;
import io.claimbuoy.platform.web.Problems;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

public class Approvals {

  static final long ALONE_UP_TO = 100_000;
  private static final int SHORTEST_TEXT = 10;
  private static final int LONGEST_TEXT = 500;
  private static final String GIVE_UP = "writeoff.approve";
  private static final String UNPOST = "unpost.approve";
  private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

  private final ApprovalStore store;
  private final Unposting unposting;
  private final PostingExceptions exceptions;
  private final ExceptionStore problems;
  private final Permissions permissions;
  private final Audit audit;
  private final TransactionTemplate transaction;

  public Approvals(
      ApprovalStore store,
      Unposting unposting,
      PostingExceptions exceptions,
      ExceptionStore problems,
      Permissions permissions,
      Audit audit,
      TransactionTemplate transaction) {
    this.store = store;
    this.unposting = unposting;
    this.exceptions = exceptions;
    this.problems = problems;
    this.permissions = permissions;
    this.audit = audit;
    this.transaction = transaction;
  }

  @Audited(AuditAction.POSTING_UNPOSTED)
  @Transactional
  public Optional<Request> unpostClaim(UUID posting, String reason) {
    text(reason, "#/reason", SHORTEST_TEXT);
    Subject subject = unposting.claim(posting);
    Payment payment = subject.row().payment();
    if (subject.movedCents() > ALONE_UP_TO) {
      return Optional.of(
          ask(
              Kind.UNPOST_CLAIM,
              payment,
              posting,
              subject.movedCents(),
              reason,
              subject.row().file().pcn(),
              subject.row().seen(),
              null));
    }
    unposting.undo(subject, reason);
    audit
        .note(AuditSubject.CLAIM_POSTING, posting, payment.practice())
        .with(AuditField.REASON, "given");
    return Optional.empty();
  }

  @Audited(AuditAction.POSTING_UNPOSTED)
  @Transactional
  public Request unpostFile(UUID remittance, String reason) {
    text(reason, "#/reason", SHORTEST_TEXT);
    File file = unposting.file(remittance);
    return ask(
        Kind.UNPOST_FILE,
        file.payment(),
        remittance,
        file.payment().totalCents(),
        reason,
        null,
        file.seen(),
        null);
  }

  @Audited(AuditAction.EXCEPTION_SOLVED)
  public Optional<Request> solve(UUID exception, Ask ask) {
    try {
      transaction.executeWithoutResult(status -> exceptions.solve(exception, ask, null));
      return Optional.empty();
    } catch (SecondPersonMissing needed) {
      return Optional.of(transaction.execute(status -> askToSolve(exception, ask, needed)));
    }
  }

  private Request askToSolve(UUID exception, Ask ask, SecondPersonMissing needed) {
    Known known = problems.hold(exception).orElseThrow(Problems::notFound);
    if (known.row().isSolved()) {
      throw PostingExceptions.alreadySolved();
    }
    return ask(
        ask.way() == WayOut.ACCEPT_TAKEBACK ? Kind.ACCEPT_TAKEBACK : Kind.POST_BY_HAND,
        known.payment(),
        exception,
        needed.cents(),
        ask.note(),
        known.row().number(),
        null,
        ask);
  }

  private Request ask(
      Kind kind,
      Payment payment,
      UUID subject,
      long cents,
      String reason,
      String number,
      String seen,
      Ask ask) {
    UUID id =
        store
            .add(
                new NewRequest(
                    kind,
                    payment.practice(),
                    subject,
                    cents,
                    reason,
                    new Detail(
                        payment.id(),
                        number,
                        Caller.ifAny().map(Caller::name).orElse(null),
                        seen,
                        ask)))
            .orElseThrow(
                () ->
                    Problems.refusal(
                        HttpStatus.CONFLICT,
                        "already-asked",
                        "Somebody has asked for this already. It waits for a second person."));
    audit.unchanged();
    audit.record(
        AuditAction.APPROVAL_ASKED,
        AuditSubject.APPROVAL,
        id,
        note -> note.with(AuditField.KIND, kind).with(AuditField.AMOUNTS, List.of(cents + "")));
    return store.find(id).orElseThrow();
  }

  @Audited(AuditAction.APPROVAL_DECIDED)
  public Request approve(UUID id, String note, Collection<String> roles) {
    if (note != null) {
      text(note, "#/note", 1);
    }
    try {
      return transaction.execute(
          status -> {
            Request request = open(id);
            if (!mayDecide(request, roles)) {
              throw Problems.refusal(
                  HttpStatus.FORBIDDEN, "above-limit", "This is more than you can agree to.");
            }
            carryOut(request);
            return decided(request, State.APPROVED, note);
          });
    } catch (Changed changed) {
      return transaction.execute(status -> decided(open(id), State.STALE, note));
    }
  }

  @Audited(AuditAction.APPROVAL_DECIDED)
  @Transactional
  public Request refuse(UUID id, String note) {
    text(note, "#/note", SHORTEST_TEXT);
    return decided(open(id), State.REFUSED, note);
  }

  @Audited(AuditAction.POSTING_VIEWED)
  @Transactional(readOnly = true)
  public Page<Request> page(UUID practice, State state, Integer limit, String cursor) {
    int size = Page.size(limit);
    List<Request> found = store.page(practice, state, Page.afterId(cursor), size + 1);
    audit
        .note(AuditSubject.PRACTICE, practice, practice)
        .with(AuditField.COUNT, Math.min(found.size(), size));
    return Page.of(found, size, one -> one.id().toString());
  }

  @NotAudited(because = "It is part of looking at what it is about, and that is recorded.")
  @Transactional(readOnly = true)
  public Optional<Request> waiting(UUID subject) {
    return store.waiting(subject);
  }

  public boolean mayDecide(Request request, Collection<String> roles) {
    return !isMine(request)
        && permissions.allows(
            roles, request.kind().isGivingUp() ? GIVE_UP : UNPOST, request.cents());
  }

  public boolean isMine(Request request) {
    return request.requestedBy().equals(TenantContext.require().actor());
  }

  private Request open(UUID id) {
    Request request = store.hold(id).orElseThrow(Problems::notFound);
    if (request.state() != State.OPEN) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "request-decided", "This request has been decided already.");
    }
    if (isMine(request)) {
      throw Problems.refusal(
          HttpStatus.FORBIDDEN, "same-person", "You asked for this. Somebody else has to decide.");
    }
    return request;
  }

  private static final class Changed extends RuntimeException {
    private static final long serialVersionUID = 1L;

    Changed(ErrorResponseException refusal) {
      super(refusal);
    }
  }

  private void carryOut(Request request) {
    try {
      book(request);
    } catch (ErrorResponseException refusal) {
      throw new Changed(refusal);
    }
  }

  private void book(Request request) {
    switch (request.kind()) {
      case UNPOST_CLAIM -> {
        Subject subject = unposting.claim(request.subject());
        unchanged(request, subject.row().seen());
        unposting.undo(subject, request.reason());
        unposted(AuditSubject.CLAIM_POSTING, request);
      }
      case UNPOST_FILE -> {
        File file = unposting.file(request.subject());
        unchanged(request, file.seen());
        unposting.begin(file, request.reason());
        unposted(AuditSubject.POSTING, request);
      }
      case POST_BY_HAND, ACCEPT_TAKEBACK ->
          exceptions.solve(request.subject(), request.detail().ask(), request.cents());
    }
  }

  private void unposted(AuditSubject subject, Request request) {
    audit.record(
        AuditAction.POSTING_UNPOSTED,
        subject,
        request.subject(),
        note -> note.with(AuditField.REASON, "given"));
  }

  private static void unchanged(Request request, String seen) {
    if (!seen.equals(request.detail().seen())) {
      throw Problems.refusal(HttpStatus.CONFLICT, "changed", "It has changed since.");
    }
  }

  private Request decided(Request request, State state, String note) {
    store.decide(request.id(), state, note);
    audit
        .note(AuditSubject.APPROVAL, request.id(), request.practice())
        .with(AuditField.KIND, request.kind())
        .with(AuditField.STATUS, state);
    return store.find(request.id()).orElseThrow();
  }

  private static void text(String text, String place, int shortest) {
    new Faults()
        .text(text, place, shortest, LONGEST_TEXT)
        .unless(text == null || !CONTROL.matcher(text).find(), place, "Write one line of text.")
        .raise();
  }
}
