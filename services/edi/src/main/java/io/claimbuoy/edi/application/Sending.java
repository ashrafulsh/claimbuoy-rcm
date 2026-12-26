package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Exchange.Line;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.Exchange.PartnerRefused;
import io.claimbuoy.edi.application.Exchange.Receipt;
import io.claimbuoy.edi.application.Exchange.Standing;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.RawFile.Reason;
import io.claimbuoy.edi.domain.RawFile.State;
import io.claimbuoy.platform.audit.NotAudited;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "the state of the file is the record")
public class Sending {

  static final Duration LEASE = Duration.ofMinutes(10);
  private static final Duration LONGEST_PUT = Duration.ofMinutes(5);

  private final FileStore store;
  private final Exchange exchange;
  private final FileMetrics metrics;
  private final TransactionTemplate transaction;

  public Sending(
      FileStore store, Exchange exchange, FileMetrics metrics, TransactionTemplate transaction) {
    this.store = store;
    this.exchange = exchange;
    this.metrics = metrics;
    this.transaction = transaction;
  }

  List<UUID> waiting(Line line) {
    return transaction.execute(status -> store.waiting(line.partner()));
  }

  void send(Line line, UUID id) {
    UUID token = UUID.randomUUID();
    if (step(id, State.PREPARED, token)) {
      put(line, get(id), token);
    } else if (step(id, State.UNKNOWN, token)) {
      ask(line, get(id), token);
    }
  }

  private boolean step(UUID id, State expected, UUID token) {
    return transaction.execute(status -> store.step(id, expected, State.UNKNOWN, token, LEASE));
  }

  private RawFile get(UUID id) {
    return transaction.execute(status -> store.find(id)).orElseThrow();
  }

  private void ask(Line line, RawFile file, UUID token) {
    Receipt receipt;
    try {
      receipt = exchange.standing(line, file.controlNumber());
    } catch (PartnerAway | PartnerRefused away) {
      end(file, token, State.UNKNOWN, null);
      throw away;
    }
    if (receipt.standing() == Standing.NOT_RECEIVED) {
      put(line, file, token);
    } else if (receipt.standing() == Standing.RECEIVING) {
      end(file, token, State.UNKNOWN, null);
    } else {
      endWith(file, token, receipt);
    }
  }

  private void put(Line line, RawFile file, UUID token) {
    Receipt receipt;
    try {
      receipt =
          exchange.send(
              line,
              file.name(),
              file.sha256(),
              file.size(),
              new StoredContent(store, transaction, file.id(), file.size(), file.sha256()),
              LONGEST_PUT);
    } catch (PartnerAway away) {
      end(file, token, State.UNKNOWN, null);
      throw away;
    } catch (PartnerRefused refused) {
      if (refused.status() == HttpStatus.CONFLICT.value()
          || refused.status() == HttpStatus.UNPROCESSABLE_CONTENT.value()) {
        end(file, token, State.QUARANTINED, Reason.REFUSED_BY_PARTNER);
        return;
      }
      end(file, token, State.PREPARED, null);
      throw refused;
    }
    endWith(file, token, receipt);
  }

  private void endWith(RawFile file, UUID token, Receipt receipt) {
    boolean same = file.sha256().equals(receipt.sha256());
    end(
        file,
        token,
        same ? State.SENT : State.QUARANTINED,
        same ? null : Reason.REFUSED_BY_PARTNER);
  }

  private void end(RawFile file, UUID token, State state, Reason reason) {
    transaction.executeWithoutResult(
        status -> store.end(file.id(), token, state, reason, file.issueCount()));
    metrics.count("OUT", state.name());
  }
}
