package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Exchange.Line;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.Exchange.PartnerRefused;
import io.claimbuoy.edi.application.Exchange.Receipt;
import io.claimbuoy.edi.application.FileStore.Outgoing;
import io.claimbuoy.edi.application.OutboundEvents.LeftOut;
import io.claimbuoy.edi.application.OutboundStore.Lease;
import io.claimbuoy.edi.application.PartnerStore.Counter;
import io.claimbuoy.edi.application.SubmissionContents.Leaving;
import io.claimbuoy.edi.application.SubmissionContents.Part;
import io.claimbuoy.edi.domain.OutboundBatch;
import io.claimbuoy.edi.domain.OutboundBatch.State;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.messaging.MessageRefused;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.x12.Claim;
import io.claimbuoy.x12.ClaimFile;
import io.claimbuoy.x12.ClaimFileWriter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "the state of the batch is the record")
public class Outbound {

  public record Desk(String contact, String phone) {}

  private record Content(String submitter, List<Leaving> claims, List<LeftOut> leftOut) {}

  private static final Logger LOG = LoggerFactory.getLogger(Outbound.class);

  static final Duration LEASE = Duration.ofMinutes(2);
  static final Duration LONGEST_PUT = Duration.ofSeconds(60);
  private static final Duration STUCK = Duration.ofMinutes(30);
  private static final int MOST_NOT_RECEIVED = 3;
  private static final int CONFLICT = HttpStatus.CONFLICT.value();
  private static final int ONLY_SET = 1;
  private static final String NOT_RECEIVED = "NOT_RECEIVED";
  private static final String RECEIVED = "RECEIVED";
  private static final String NO_PARTNER = "NO_PARTNER";
  private static final String KIND = "837";
  private static final String VERSION = "005010X222A1";

  private final OutboundStore store;
  private final PartnerStore partners;
  private final FileStore files;
  private final Exchange exchange;
  private final SubmissionContents contents;
  private final OutboundEvents events;
  private final FileMetrics metrics;
  private final TransactionTemplate transaction;
  private final Desk desk;
  private final Clock clock;
  private final Lines lines;
  private final ClaimFileWriter writer = new ClaimFileWriter();

  public Outbound(
      OutboundStore store,
      PartnerStore partners,
      FileStore files,
      Exchange exchange,
      SubmissionContents contents,
      OutboundEvents events,
      FileMetrics metrics,
      TransactionTemplate transaction,
      Desk desk,
      Clock clock) {
    this.store = store;
    this.partners = partners;
    this.files = files;
    this.exchange = exchange;
    this.contents = contents;
    this.events = events;
    this.metrics = metrics;
    this.transaction = transaction;
    this.desk = desk;
    this.clock = clock;
    this.lines = new Lines(partners, transaction);
  }

  public void send(UUID id, UUID practice, UUID payer) {
    transaction.executeWithoutResult(status -> store.begin(id, practice, payer, clock.instant()));
    UUID token = UUID.randomUUID();
    Optional<OutboundBatch> mine =
        transaction.execute(status -> store.take(lease(id, token), clock.instant()));
    if (mine.isEmpty()) {
      leaveToOthers(id);
      return;
    }
    try {
      goOn(mine.get(), token);
    } catch (RuntimeException failed) {
      transaction.executeWithoutResult(status -> store.release(lease(id, token)));
      throw failed;
    }
  }

  private Lease lease(UUID batch, UUID token) {
    return new Lease(batch, token, clock.instant().plus(LEASE));
  }

  private void leaveToOthers(UUID id) {
    OutboundBatch known = transaction.execute(status -> store.find(id)).orElseThrow();
    if (known.state() == State.ABANDONED) {
      lookForALateArrival(known);
    } else if (!known.state().isOver()) {
      throw new IllegalStateException("another worker has the batch " + id);
    }
  }

  private void goOn(OutboundBatch batch, UUID token) {
    switch (batch.state()) {
      case BUILDING -> build(batch, token);
      case PREPARED -> put(batch, State.PREPARED, token, batch.notReceived());
      default -> ask(batch, token);
    }
  }

  private void build(OutboundBatch batch, UUID token) {
    Optional<Partner> partner = transaction.execute(status -> partners.ofPayer(batch.payer()));
    if (partner.isEmpty()) {
      settle(batch, token, State.HELD, NO_PARTNER, null);
      return;
    }
    Content content = content(batch, token);
    if (content.claims().isEmpty()) {
      endWithoutAFile(batch, token, content);
      return;
    }
    boolean isMine =
        Boolean.TRUE.equals(
            transaction.execute(status -> keep(batch, token, partner.get(), content)));
    if (isMine) {
      put(
          transaction.execute(status -> store.find(batch.id())).orElseThrow(),
          State.PREPARED,
          token,
          0);
    }
  }

  private Content content(OutboundBatch batch, UUID token) {
    List<Leaving> fit = new ArrayList<>();
    List<LeftOut> leftOut = new ArrayList<>();
    UUID after = null;
    String submitter;
    int position = 1;
    do {
      Part part = contents.of(batch.id(), after);
      if (!part.practice().equals(batch.practice())) {
        throw new MessageRefused("The batch belongs to another practice.");
      }
      Set<UUID> own = own(batch, token, part, position);
      for (Leaving claim : part.claims()) {
        if (!own.contains(claim.submission())) {
          LOG.atError()
              .addKeyValue("batch", batch.id())
              .addKeyValue("submission", claim.submission())
              .log("another batch has this submission");
          continue;
        }
        writer
            .check(claim.content())
            .ifPresentOrElse(
                fault ->
                    leftOut.add(
                        new LeftOut(claim.submission(), fault.field(), fault.code().name())),
                () -> fit.add(claim));
      }
      position += part.claims().size();
      submitter = part.submitter();
      after = part.next();
    } while (after != null);
    return new Content(submitter, fit, leftOut);
  }

  private Set<UUID> own(OutboundBatch batch, UUID token, Part part, int position) {
    return transaction.execute(
        status -> {
          if (!store.extend(lease(batch.id(), token))) {
            throw new IllegalStateException("another worker took the batch " + batch.id());
          }
          return part.claims().isEmpty() ? Set.of() : store.fill(batch, part.claims(), position);
        });
  }

  private boolean keep(OutboundBatch batch, UUID token, Partner partner, Content content) {
    Instant now = clock.instant();
    int number = partners.take(partner.id(), Counter.ISA, 1).at(0);
    UUID file =
        files
            .prepare(
                List.of(
                    Outgoing.of(
                        partner,
                        KIND,
                        number,
                        now,
                        List.of(
                            new Reading.Set(
                                number,
                                KIND,
                                "%09d".formatted(ONLY_SET),
                                VERSION,
                                true,
                                List.of())),
                        out -> writer.write(out, file(batch, partner, number, now, content)))))
            .getFirst();
    if (!store.prepared(
        lease(batch.id(), token), partner.id(), file, content.claims().size(), now)) {
      throw new IllegalStateException("another worker took the batch " + batch.id());
    }
    tellLeftOut(batch, content);
    return true;
  }

  private ClaimFile file(
      OutboundBatch batch, Partner partner, int number, Instant now, Content content) {
    List<Claim> claims = content.claims().stream().map(Leaving::content).toList();
    return new ClaimFile(
        Inquiries.envelope(partner, number, now),
        number,
        ONLY_SET,
        new ClaimFile.Header(
            batch.id().toString().replace("-", ""),
            content.submitter(),
            desk.contact(),
            desk.phone(),
            partner.details().name()),
        claims);
  }

  private void tellLeftOut(OutboundBatch batch, Content content) {
    if (!content.leftOut().isEmpty()) {
      store.leaveOut(content.leftOut().stream().map(LeftOut::submissionId).toList());
      events.leftOut(batch, content.leftOut());
    }
  }

  private void endWithoutAFile(OutboundBatch batch, UUID token, Content content) {
    transaction.executeWithoutResult(
        status -> {
          if (store.settle(
              lease(batch.id(), token),
              State.BUILDING,
              State.ABANDONED,
              "ALL_LEFT_OUT",
              null,
              clock.instant())) {
            tellLeftOut(batch, content);
          }
        });
  }

  private RawFile file(OutboundBatch batch) {
    return transaction.execute(status -> files.find(batch.file())).orElseThrow();
  }

  private void put(OutboundBatch batch, State expected, UUID token, int notReceived) {
    Optional<Line> line = lines.to(batch.partner());
    if (line.isEmpty()) {
      settle(batch, expected, token, State.HELD, NO_PARTNER, null);
      return;
    }
    RawFile file = file(batch);
    boolean isMine =
        Boolean.TRUE.equals(
            transaction.execute(
                status ->
                    store.putting(
                        lease(batch.id(), token), expected, notReceived, clock.instant())));
    if (!isMine) {
      return;
    }
    Receipt receipt;
    try {
      receipt =
          exchange.send(
              line.get(),
              file.name(),
              file.sha256(),
              file.size(),
              new StoredContent(files, transaction, file.id(), file.size(), file.sha256()),
              LONGEST_PUT);
    } catch (PartnerAway away) {
      settle(batch, State.SENDING, token, State.UNKNOWN, null, null);
      return;
    } catch (PartnerRefused refused) {
      settle(
          batch,
          State.SENDING,
          token,
          State.REFUSED,
          refused.status() == CONFLICT ? OutboundBatch.NUMBER_REUSED : "HTTP_" + refused.status(),
          "REFUSED_" + refused.status());
      return;
    }
    received(batch, State.SENDING, token, file, receipt);
  }

  private void received(
      OutboundBatch batch, State expected, UUID token, RawFile file, Receipt receipt) {
    if (file.sha256().equals(receipt.sha256())) {
      settle(batch, expected, token, State.SENT, null, RECEIVED);
    } else {
      settle(batch, expected, token, State.REFUSED, OutboundBatch.NUMBER_REUSED, "RECEIVED_OTHER");
    }
  }

  private void ask(OutboundBatch batch, UUID token) {
    Optional<Line> line = lines.to(batch.partner());
    if (line.isEmpty()) {
      settle(batch, token, State.UNKNOWN, NO_PARTNER, null);
      return;
    }
    Receipt receipt;
    try {
      receipt = exchange.standing(line.get(), batch.controlNumber());
    } catch (PartnerAway away) {
      settle(batch, token, State.UNKNOWN, null, null);
      return;
    } catch (PartnerRefused refused) {
      String code = "HTTP_" + refused.status();
      settle(batch, token, State.UNKNOWN, code, "REFUSED_" + refused.status());
      return;
    }
    switch (receipt.standing()) {
      case RECEIVED -> received(batch, batch.state(), token, file(batch), receipt);
      case RECEIVING -> settle(batch, token, State.UNKNOWN, null, "RECEIVING");
      case NOT_RECEIVED -> {
        if (batch.notReceived() < MOST_NOT_RECEIVED) {
          put(batch, batch.state(), token, batch.notReceived() + 1);
        } else {
          settle(batch, token, State.HELD, NOT_RECEIVED, NOT_RECEIVED);
        }
      }
    }
  }

  private void settle(OutboundBatch batch, UUID token, State to, String code, String answer) {
    settle(batch, batch.state(), token, to, code, answer);
  }

  private void settle(
      OutboundBatch batch, State expected, UUID token, State to, String code, String answer) {
    boolean isSettled =
        Boolean.TRUE.equals(
            transaction.execute(
                status -> {
                  if (!store.settle(
                      lease(batch.id(), token), expected, to, code, answer, clock.instant())) {
                    return false;
                  }
                  if (batch.file() != null) {
                    files.settle(batch.file(), to);
                  }
                  if (to == State.SENT) {
                    events.sent(batch);
                  } else if (to != State.UNKNOWN || batch.state() != State.UNKNOWN) {
                    events.held(batch, to, code);
                  }
                  return true;
                }));
    if (isSettled) {
      metrics.count("OUT", to.name());
    }
  }

  private void lookForALateArrival(OutboundBatch batch) {
    if (batch.lastPutAt() == null) {
      return;
    }
    Optional<Line> line = lines.to(batch.partner());
    if (line.isEmpty() || !hasOurFile(line.get(), batch)) {
      return;
    }
    transaction.executeWithoutResult(
        status -> {
          if (store.arrivedLate(batch.id(), clock.instant())) {
            events.arrivedLate(batch);
            metrics.arrivedLate();
          }
        });
  }

  private boolean hasOurFile(Line line, OutboundBatch batch) {
    try {
      Receipt receipt = exchange.standing(line, batch.controlNumber());
      return receipt.standing() == Exchange.Standing.RECEIVED
          && file(batch).sha256().equals(receipt.sha256());
    } catch (PartnerAway | PartnerRefused silent) {
      return false;
    }
  }

  public void begin() {
    Instant now = clock.instant();
    transaction.executeWithoutResult(
        status -> {
          store
              .holdStuck(now.minus(STUCK), now)
              .forEach(batch -> events.held(batch, State.HELD, batch.code()));
          store
              .doubtLost(now.minus(STUCK), now)
              .forEach(batch -> events.held(batch, State.UNKNOWN, null));
          events.send(store.dueQuestions(now));
          metrics.unknown(TenantContext.require().tenant(), store.unknown());
        });
  }
}
