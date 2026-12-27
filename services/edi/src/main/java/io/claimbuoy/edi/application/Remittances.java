package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.RemitStore.Filter;
import io.claimbuoy.edi.application.RemitStore.ShownClaim;
import io.claimbuoy.edi.domain.Remittance;
import io.claimbuoy.edi.domain.Remittance.State;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

public class Remittances {

  private static final int MOST_SHOWN = 500;

  private final RemitStore store;
  private final RemitIntake intake;
  private final Audit audit;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public Remittances(
      RemitStore store,
      RemitIntake intake,
      Audit audit,
      TransactionTemplate transaction,
      Clock clock) {
    this.store = store;
    this.intake = intake;
    this.audit = audit;
    this.transaction = transaction;
    this.clock = clock;
  }

  @NotAudited(because = "it names no patient")
  public Page<Remittance> page(Filter filter, String cursor, Integer limit) {
    int size = Page.size(limit);
    UUID last = Page.afterId(cursor);
    return Page.of(
        transaction.execute(status -> store.page(filter, last, size + 1)),
        size,
        remittance -> remittance.id().toString());
  }

  @NotAudited(because = "it names no patient")
  public Remittance.Detail get(UUID id) {
    return transaction.execute(status -> store.detail(found(id), MOST_SHOWN));
  }

  @NotAudited(because = "it names no patient")
  public Remittance.Twin twin(UUID id) {
    return transaction.execute(
        status -> {
          UUID twin = found(id).twinId();
          if (twin == null) {
            throw Problems.notFound();
          }
          return new Remittance.Twin(found(twin), store.sameClaims(id, twin));
        });
  }

  @Audited(AuditAction.REMITTANCE_VIEWED)
  public Page<ShownClaim> claims(UUID id, String cursor, Integer limit) {
    int size = Page.size(limit);
    int after = position(cursor);
    return transaction.execute(
        status -> {
          Remittance remittance = found(id);
          Page<ShownClaim> page =
              Page.of(
                  store.shown(id, after, size + 1),
                  size,
                  shown -> Integer.toString(shown.claim().position()));
          audit
              .note(AuditSubject.REMITTANCE, id, remittance.practiceId())
              .with(AuditField.COUNT, page.items().size());
          return page;
        });
  }

  private static int position(String cursor) {
    String after = Page.after(cursor);
    try {
      return after.isEmpty() ? 0 : Integer.parseInt(after);
    } catch (NumberFormatException wrong) {
      throw Page.wrongCursor();
    }
  }

  @Audited(AuditAction.REMITTANCE_RELEASED)
  public Remittance.Detail release(UUID id, String because) {
    return decide(
        id,
        because,
        remittance -> {
          if (remittance.state() != State.DUPLICATE_SUSPECT
              || !store.move(id, State.DUPLICATE_SUSPECT, State.CHECKED, clock.instant())) {
            throw refusal(
                "remittance-not-releasable",
                "Only a suspected duplicate can be released. A payment that does not add up needs a"
                    + " corrected file from the payer.");
          }
          intake.release(List.of(id));
        });
  }

  @Audited(AuditAction.REMITTANCE_DISCARDED)
  public Remittance.Detail discard(UUID id, String because) {
    return decide(
        id,
        because,
        remittance -> {
          if (remittance.state() != State.HELD && remittance.state() != State.DUPLICATE_SUSPECT
              || !store.move(id, remittance.state(), State.DISCARDED, clock.instant())) {
            throw refusal(
                "remittance-not-held", "Only a payment that waits for a person can be discarded.");
          }
        });
  }

  @Audited(AuditAction.REMITTANCE_ASSIGNED)
  public Remittance.Detail assign(UUID id, UUID practice, UUID payer, String because) {
    if (!TenantContext.require().allPractices()) {
      throw Problems.refusal(
          HttpStatus.FORBIDDEN,
          "all-practices-needed",
          "Only a person with access to all practices may say whom a payment belongs to.");
    }
    return decide(
        id,
        because,
        remittance -> {
          if (!remittance.needsAnOwner()) {
            throw refusal(
                "remittance-has-an-owner", "This payment does not wait for a practice or a payer.");
          }
          if (!store.assign(id, practice, payer)) {
            throw Problems.refusal(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "owner-unknown",
                "Choose a practice of this organization and a payer of this clearinghouse.");
          }
          intake.settle(State.HELD, remittance.rawFileId(), List.of(remittance.place()));
        });
  }

  private Remittance.Detail decide(UUID id, String because, Consumer<Remittance> step) {
    new Faults().text(because, "#/reason", 10, 500).raise();
    return transaction.execute(
        status -> {
          Remittance remittance = store.lock(id).orElseThrow(Problems::notFound);
          step.accept(remittance);
          Remittance.Detail after = store.detail(found(id), MOST_SHOWN);
          audit
              .note(AuditSubject.REMITTANCE, id, after.remittance().practiceId())
              .with(AuditField.STATUS, remittance.state())
              .with(AuditField.REASON, because);
          return after;
        });
  }

  private Remittance found(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  private static ErrorResponseException refusal(String code, String detail) {
    return Problems.refusal(HttpStatus.CONFLICT, code, detail);
  }
}
