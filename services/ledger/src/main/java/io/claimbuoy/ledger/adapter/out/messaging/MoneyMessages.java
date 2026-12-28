package io.claimbuoy.ledger.adapter.out.messaging;

import io.claimbuoy.ledger.application.DepositStore.Pair;
import io.claimbuoy.ledger.application.JournalStore.Dated;
import io.claimbuoy.ledger.application.MoneyEvents;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Component;

@Component
class MoneyMessages implements MoneyEvents {

  private static final String TOPIC = "cb.ledger.money.v1";

  private record Line(
      int account,
      long cents,
      UUID chargeLineId,
      UUID encounterId,
      UUID claimId,
      UUID payerId,
      UUID patientAccountId,
      UUID remittanceId,
      LocalDate serviceDate) {

    static Line of(JournalLine line) {
      Dimensions about = line.about();
      return new Line(
          line.account().code(),
          line.cents(),
          about.chargeLine(),
          about.encounter(),
          about.claim(),
          about.payer(),
          about.patientAccount(),
          about.remittance(),
          about.serviceDate());
    }
  }

  private record JournalPosted(
      UUID entryId,
      UUID practiceId,
      String kind,
      LocalDate effectiveOn,
      LocalDate originalDate,
      String sourceType,
      UUID sourceId,
      UUID reversesEntryId,
      List<Line> lines) {}

  private record DepositMatched(
      UUID depositId,
      int attempt,
      UUID practiceId,
      UUID payerId,
      UUID remittanceId,
      LocalDate depositDate,
      long cents) {}

  private record PeriodChanged(UUID practiceId, LocalDate month) {}

  private final Outbox outbox;

  MoneyMessages(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void posted(Map<UUID, Dated> entries) {
    outbox.publish(
        entries.entrySet().stream().map(one -> message(one.getKey(), one.getValue())).toList());
  }

  @Override
  public void matched(List<Pair> pairs) {
    outbox.publish(
        pairs.stream()
            .map(
                one ->
                    new Message(
                        TOPIC,
                        "DepositMatched",
                        one.remittance(),
                        one.practice(),
                        new DepositMatched(
                            one.deposit(),
                            one.attempt(),
                            one.practice(),
                            one.payer(),
                            one.remittance(),
                            one.day(),
                            one.cents())))
            .toList());
  }

  @Override
  public void periodClosed(UUID practice, LocalDate month) {
    changed("PeriodClosed", practice, month);
  }

  @Override
  public void periodReopened(UUID practice, LocalDate month) {
    changed("PeriodReopened", practice, month);
  }

  private void changed(String type, UUID practice, LocalDate month) {
    outbox.publish(
        List.of(new Message(TOPIC, type, practice, practice, new PeriodChanged(practice, month))));
  }

  private static Message message(UUID id, Dated dated) {
    JournalEntry entry = dated.entry();
    return new Message(
        TOPIC,
        "JournalPosted",
        subject(entry),
        entry.practice(),
        new JournalPosted(
            id,
            entry.practice(),
            entry.kind().name(),
            dated.day(),
            dated.askedDay(),
            entry.source().type().name(),
            entry.source().id(),
            entry.reverses(),
            entry.lines().stream().map(Line::of).toList()));
  }

  private static UUID subject(JournalEntry entry) {
    UUID claim = first(entry, Dimensions::claim);
    UUID account = first(entry, Dimensions::patientAccount);
    return claim != null ? claim : Objects.requireNonNullElse(account, entry.practice());
  }

  private static UUID first(JournalEntry entry, Function<Dimensions, UUID> dimension) {
    return entry.lines().stream()
        .map(line -> dimension.apply(line.about()))
        .filter(Objects::nonNull)
        .findFirst()
        .orElse(null);
  }
}
