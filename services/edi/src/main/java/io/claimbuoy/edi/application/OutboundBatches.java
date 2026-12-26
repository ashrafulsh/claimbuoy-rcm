package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.Exchange.PartnerRefused;
import io.claimbuoy.edi.application.Exchange.Receipt;
import io.claimbuoy.edi.application.Exchange.Standing;
import io.claimbuoy.edi.application.OutboundStore.Filter;
import io.claimbuoy.edi.domain.OutboundBatch;
import io.claimbuoy.edi.domain.OutboundBatch.State;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

public class OutboundBatches {

  private final OutboundStore store;
  private final FileStore files;
  private final Exchange exchange;
  private final OutboundEvents events;
  private final Lines lines;
  private final Audit audit;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public OutboundBatches(
      OutboundStore store,
      PartnerStore partners,
      FileStore files,
      Exchange exchange,
      OutboundEvents events,
      Audit audit,
      TransactionTemplate transaction,
      Clock clock) {
    this.store = store;
    this.files = files;
    this.exchange = exchange;
    this.events = events;
    this.lines = new Lines(partners, transaction);
    this.audit = audit;
    this.transaction = transaction;
    this.clock = clock;
  }

  @NotAudited(because = "it counts and names nobody")
  public OutboundBatch get(UUID id) {
    return transaction.execute(status -> store.find(id)).orElseThrow(Problems::notFound);
  }

  @NotAudited(because = "it counts and names nobody")
  public Page<OutboundBatch> page(Filter filter, String cursor, Integer limit) {
    int size = Page.size(limit);
    UUID last = Page.afterId(cursor);
    return Page.of(
        transaction.execute(status -> store.page(filter, last, size + 1)),
        size,
        batch -> batch.id().toString());
  }

  @Audited(AuditAction.BATCH_SENT_AGAIN)
  public OutboundBatch sendAgain(UUID id) {
    OutboundBatch seen = get(id);
    if (!seen.maySendAgain()) {
      throw seen.state().waitsForAPerson()
          ? refusal(
              "number-reused",
              "The clearinghouse has another file under this number. Mark the batch as not sent and send its claims in a new one.")
          : moved();
    }
    transaction.executeWithoutResult(
        status -> {
          if (!store.sendAgain(id, clock.instant())) {
            throw moved();
          }
          if (seen.file() != null) {
            files.settle(seen.file(), State.PREPARED);
          }
          events.send(List.of(seen));
          note(seen);
        });
    return get(id);
  }

  @Audited(AuditAction.BATCH_MARKED_NOT_SENT)
  public OutboundBatch markNotSent(UUID id) {
    OutboundBatch seen = get(id);
    if (!seen.state().waitsForAPerson() && seen.state() != State.UNKNOWN) {
      throw moved();
    }
    if (!seen.mayBeGivenUp(clock.instant())) {
      throw answerNeeded(
          "The file left less than 10 minutes ago and may still arrive. Try again later.");
    }
    String answer = seen.lastPutAt() == null ? null : proof(seen);
    transaction.executeWithoutResult(
        status -> {
          if (!store.giveUp(seen, answer, clock.instant())) {
            throw moved();
          }
          if (seen.file() != null) {
            files.settle(seen.file(), State.ABANDONED);
          }
          events.abandoned(seen);
          note(seen);
        });
    return get(id);
  }

  private String proof(OutboundBatch batch) {
    Receipt receipt;
    try {
      receipt =
          exchange.standing(
              lines.to(batch.partner()).orElseThrow(OutboundBatches::silent),
              batch.controlNumber());
    } catch (PartnerAway | PartnerRefused away) {
      throw silent();
    }
    if (receipt.standing() == Standing.NOT_RECEIVED) {
      return "NOT_RECEIVED";
    }
    RawFile file = transaction.execute(status -> files.find(batch.file())).orElseThrow();
    if (receipt.standing() == Standing.RECEIVED && !file.sha256().equals(receipt.sha256())) {
      return "RECEIVED_OTHER";
    }
    throw answerNeeded(
        receipt.standing() == Standing.RECEIVED
            ? "The clearinghouse has this file. The batch will show as sent soon."
            : "The clearinghouse is receiving this file now. Try again later.");
  }

  private void note(OutboundBatch batch) {
    audit
        .note(AuditSubject.CLAIM_BATCH, batch.id(), batch.practice())
        .with(AuditField.STATUS, batch.state())
        .with(AuditField.COUNT, batch.claims());
  }

  private static ErrorResponseException silent() {
    return answerNeeded("The clearinghouse does not say whether it has the file. Try again later.");
  }

  private static ErrorResponseException answerNeeded(String detail) {
    return refusal("partner-answer-needed", detail);
  }

  private static ErrorResponseException moved() {
    return refusal("batch-moved", "This batch does not wait for a person any more.");
  }

  private static ErrorResponseException refusal(String code, String detail) {
    return Problems.refusal(HttpStatus.CONFLICT, code, detail);
  }
}
