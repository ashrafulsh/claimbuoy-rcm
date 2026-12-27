package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.RawFile.Reason;
import io.claimbuoy.edi.domain.RawFile.State;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.x12.X12Event.AuthorizationAnswer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "the state of the file is the record")
public class Processing {

  static final Duration LEASE = Duration.ofMinutes(5);

  private final FileStore store;
  private final PartnerStore partners;
  private final Answering answering;
  private final Acknowledging acknowledging;
  private final Authorizations authorizations;
  private final RemitIntake remittances;
  private final FileMetrics metrics;
  private final TransactionTemplate transaction;

  public Processing(
      FileStore store,
      PartnerStore partners,
      Answering answering,
      Acknowledging acknowledging,
      Authorizations authorizations,
      RemitIntake remittances,
      FileMetrics metrics,
      TransactionTemplate transaction) {
    this.store = store;
    this.partners = partners;
    this.answering = answering;
    this.acknowledging = acknowledging;
    this.authorizations = authorizations;
    this.remittances = remittances;
    this.metrics = metrics;
    this.transaction = transaction;
  }

  public void process(UUID id) {
    UUID token = UUID.randomUUID();
    if (!Boolean.TRUE.equals(transaction.execute(status -> begin(id, token)))) {
      return;
    }
    try {
      work(id, token);
    } catch (RuntimeException broken) {
      stepBack(id, token, broken);
      throw broken;
    }
  }

  private void stepBack(UUID id, UUID token, RuntimeException broken) {
    try {
      transaction.executeWithoutResult(status -> store.stepBack(id, token));
    } catch (RuntimeException alsoBroken) {
      broken.addSuppressed(alsoBroken);
    }
  }

  private void work(UUID id, UUID token) {
    RawFile file = transaction.execute(status -> store.find(id)).orElseThrow();
    Partner partner = transaction.execute(status -> partners.find(file.partnerId())).orElseThrow();
    Reading reading = read(file);
    Optional<Reason> trouble = reading.trouble(partner.details(), file.waived());
    List<AuthorizationAnswer> decided =
        trouble.isEmpty() ? authorizations.in(file, reading) : List.of();
    if (trouble.isEmpty() && !kept(file, partner, reading, decided, token)) {
      trouble = Optional.of(Reason.CONTROL_NUMBER_REUSED);
    }
    trouble.ifPresent(
        reason ->
            transaction.executeWithoutResult(
                status -> {
                  if (reason == Reason.UNREADABLE) {
                    answering.refuse(partner, reading);
                  }
                  end(id, token, State.QUARANTINED, reason, reading.issues());
                }));
  }

  private boolean begin(UUID id, UUID token) {
    return store.step(id, State.RECEIVED, State.PROCESSING, token, LEASE)
        || store.step(id, State.PROCESSING, State.PROCESSING, token, LEASE);
  }

  private Reading read(RawFile file) {
    try {
      return FileReading.of(
          new StoredContent(store, transaction, file.id(), file.size(), file.sha256()));
    } catch (IOException broken) {
      throw new UncheckedIOException(broken);
    }
  }

  private boolean kept(
      RawFile file,
      Partner partner,
      Reading reading,
      List<AuthorizationAnswer> decided,
      UUID token) {
    return transaction.execute(
        status -> {
          if (!store.keep(file, reading)) {
            status.setRollbackOnly();
            return false;
          }
          answering.answer(partner, reading);
          acknowledging.tell(file.id(), reading);
          authorizations.pushed(file, decided);
          remittances.arrived(file.id(), reading);
          end(
              file.id(),
              token,
              reading.issues() > 0 ? State.PROCESSED_WITH_ISSUES : State.PROCESSED,
              null,
              reading.issues());
          return true;
        });
  }

  private void end(UUID id, UUID token, State state, Reason reason, int issues) {
    store.end(id, token, state, reason, issues);
    metrics.count("IN", state.name());
  }
}
