package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Exchange.Line;
import io.claimbuoy.edi.application.Exchange.Offer;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.Exchange.PartnerRefused;
import io.claimbuoy.edi.application.FileStore.Known;
import io.claimbuoy.edi.domain.FileId;
import io.claimbuoy.edi.domain.FileName;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "the rows of partners and files are the record")
public class Polls {

  private static final Duration HELD_TOO_LONG = Duration.ofHours(1);
  private static final Duration REMITTANCE_HELD_TOO_LONG = Duration.ofDays(1);
  private static final Duration ABANDONED = Duration.ofHours(1);
  private static final Duration SEEN_BY_THEN = Duration.ofDays(7);
  private static final Duration INTERRUPTED = Duration.ofMinutes(3);
  private static final Duration ROUND = Duration.ofMinutes(5);
  private static final Duration OCCUPIED = Duration.ofMinutes(15);
  private static final int MOST_OF_A_ROUND = 100;
  private static final int MOST_AWAY = 2;

  private final PartnerStore partners;
  private final FileStore files;
  private final RemitStore remittances;
  private final Exchange exchange;
  private final Intake intake;
  private final Sending sending;
  private final Outbox outbox;
  private final FileMetrics metrics;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public Polls(
      PartnerStore partners,
      FileStore files,
      RemitStore remittances,
      Exchange exchange,
      Intake intake,
      Sending sending,
      Outbox outbox,
      FileMetrics metrics,
      TransactionTemplate transaction,
      Clock clock) {
    this.partners = partners;
    this.files = files;
    this.remittances = remittances;
    this.exchange = exchange;
    this.intake = intake;
    this.sending = sending;
    this.outbox = outbox;
    this.metrics = metrics;
    this.transaction = transaction;
    this.clock = clock;
  }

  public void begin() {
    Instant now = clock.instant();
    transaction.executeWithoutResult(
        status -> {
          outbox.enqueue(
              partners.due(now, now.plus(OCCUPIED)).stream()
                  .map(
                      partner ->
                          new Message(
                              "cb.edi.poll-partner",
                              "PollPartner",
                              partner,
                              null,
                              Map.of("partnerId", partner)))
                  .toList());
          files.discardAbandoned(now.minus(ABANDONED));
          files.interrupted(now.minus(INTERRUPTED)).forEach(this::goOn);
          metrics.measured(
              TenantContext.require().tenant(),
              partners.oldestContact().orElse(now),
              files.quarantinedBetween(now.minus(SEEN_BY_THEN), now.minus(HELD_TOO_LONG)),
              remittances.waitingSince(now.minus(REMITTANCE_HELD_TOO_LONG)));
        });
  }

  private void goOn(FileStore.Interrupted file) {
    if (file.givenUp()) {
      metrics.count("IN", RawFile.State.QUARANTINED.name());
    } else {
      intake.process(file.id());
    }
  }

  public void poll(UUID id) {
    try {
      Optional<Partner> found = transaction.execute(status -> partners.find(id));
      if (found.isPresent() && found.get().details().status() == Partner.Status.ACTIVE) {
        poll(found.get());
      }
    } finally {
      transaction.executeWithoutResult(status -> partners.polled(id));
    }
  }

  private void poll(Partner partner) {
    UUID id = partner.id();
    Line line =
        Exchange.line(partner, transaction.execute(status -> partners.secret(id)).orElseThrow());
    Instant end = clock.instant().plus(ROUND);
    List<RuntimeException> troubles = new ArrayList<>();
    try {
      List<Offer> offers = exchange.offers(line);
      transaction.executeWithoutResult(status -> partners.contacted(id, clock.instant()));
      take(line, offers, end, troubles);
      each(sending.waiting(line), end, troubles, file -> sending.send(line, file));
    } catch (PartnerAway | PartnerRefused trouble) {
      troubles.add(trouble);
    }
    if (!troubles.isEmpty()) {
      note(id, troubles.getFirst());
    }
  }

  private <T> void each(
      List<T> all, Instant end, List<RuntimeException> troubles, Consumer<T> work) {
    int away = 0;
    for (T one : all) {
      if (away == MOST_AWAY || clock.instant().isAfter(end)) {
        return;
      }
      try {
        work.accept(one);
      } catch (PartnerRefused refused) {
        troubles.add(refused);
      } catch (PartnerAway trouble) {
        troubles.add(trouble);
        away++;
      }
    }
  }

  private void note(UUID partner, RuntimeException trouble) {
    transaction.executeWithoutResult(status -> partners.troubled(partner, trouble.getMessage()));
  }

  private void take(Line line, List<Offer> offers, Instant end, List<RuntimeException> troubles) {
    Map<String, Known> known =
        transaction
            .execute(
                status ->
                    files.known(line.partner(), offers.stream().map(Offer::id).distinct().toList()))
            .stream()
            .collect(Collectors.toMap(one -> one.offer() + one.sha256(), Function.identity()));
    List<Offer> open =
        offers.stream()
            .filter(offer -> !isTooLarge(known.get(offer.id() + offer.sha256())))
            .collect(Collectors.toCollection(ArrayList::new));
    Collections.shuffle(open);
    each(
        open.stream().limit(MOST_OF_A_ROUND).toList(),
        end,
        troubles,
        offer -> take(line, offer, known.get(offer.id() + offer.sha256())));
  }

  private static boolean isTooLarge(Known file) {
    return file != null && file.reason() == RawFile.Reason.TOO_LARGE;
  }

  private void take(Line line, Offer offer, Known known) {
    Optional<UUID> taken =
        known == null
            ? exchange.fetch(
                line, offer.id(), content -> intake.take(line.partner(), offer, content))
            : Optional.of(known.id());
    if (taken.isEmpty()) {
      refuse(line, offer);
      return;
    }
    exchange.confirm(line, offer.id());
    transaction.executeWithoutResult(status -> files.confirmed(taken.get(), clock.instant()));
  }

  private void refuse(Line line, Offer offer) {
    transaction.executeWithoutResult(
        status ->
            files.refuseTooLarge(
                new FileStore.Arrived(
                    FileId.at(clock.instant()),
                    line.partner(),
                    offer.id(),
                    FileName.shown(offer.name()),
                    HexFormat.of().parseHex(offer.sha256()),
                    Intake.LARGEST + 1)));
    metrics.count("IN", RawFile.State.QUARANTINED.name());
  }
}
