package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.FileStore.Outgoing;
import io.claimbuoy.edi.application.PartnerStore.Counter;
import io.claimbuoy.edi.domain.ControlNumbers;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.edi.domain.Reading.Interchange;
import io.claimbuoy.x12.SyntaxAnswer;
import io.claimbuoy.x12.TaOne;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class Answering {

  private static final String PAYMENT = "835";
  private static final String PAYMENT_GROUP = "HP";
  private static final String ANSWER_VERSION = "005010X231A1";

  private final PartnerStore partners;
  private final FileStore files;
  private final Clock clock;

  public Answering(PartnerStore partners, FileStore files, Clock clock) {
    this.partners = partners;
    this.files = files;
    this.clock = clock;
  }

  void refuse(Partner partner, Reading reading) {
    write(
        partner,
        reading.interchanges().stream()
            .filter(one -> one.asksForAnswer() && !one.accepted())
            .filter(one -> one.isBetween(partner.details()))
            .toList(),
        List.of());
  }

  void answer(Partner partner, Reading reading) {
    List<Interchange> asking =
        reading.interchanges().stream()
            .filter(one -> one.asksForAnswer() && one.accepted())
            .toList();
    List<Interchange> paying =
        reading.interchanges().stream().filter(one -> !payments(one).isEmpty()).toList();
    write(partner, asking, paying);
  }

  private void write(Partner partner, List<Interchange> asking, List<Interchange> paying) {
    int count = asking.size() + paying.size();
    if (count == 0) {
      return;
    }
    Instant now = clock.instant();
    ControlNumbers numbers = partners.take(partner.id(), Counter.ISA, count);
    List<Outgoing> answers = new ArrayList<>();
    for (Interchange one : asking) {
      answers.add(envelopeAnswer(partner, one, numbers.at(answers.size()), now));
    }
    if (!paying.isEmpty()) {
      ControlNumbers groups = partners.take(partner.id(), Counter.GS, paying.size());
      ControlNumbers sets =
          partners.take(
              partner.id(),
              Counter.ST,
              paying.stream().mapToInt(one -> payments(one).size()).sum());
      int set = 0;
      for (int at = 0; at < paying.size(); at++) {
        List<SyntaxAnswer> payments = payments(paying.get(at));
        answers.add(
            syntaxAnswer(
                partner, payments, numbers.at(answers.size()), groups.at(at), sets.at(set), now));
        set += payments.size();
      }
    }
    files.prepare(answers);
  }

  private static List<SyntaxAnswer> payments(Interchange interchange) {
    Map<Integer, List<Reading.Set>> groups = new LinkedHashMap<>();
    interchange.sets().stream()
        .filter(set -> set.type().equals(PAYMENT))
        .forEach(
            set -> groups.computeIfAbsent(set.groupControl(), group -> new ArrayList<>()).add(set));
    return groups.entrySet().stream()
        .map(
            group ->
                new SyntaxAnswer(
                    PAYMENT_GROUP,
                    group.getKey(),
                    group.getValue().getFirst().version(),
                    group.getValue().stream()
                        .map(set -> new SyntaxAnswer.Set(set.type(), set.control(), set.accepted()))
                        .toList()))
        .toList();
  }

  private Outgoing envelopeAnswer(Partner partner, Interchange about, int number, Instant now) {
    TaOne answer =
        new TaOne(
            about.controlNumber(),
            about.createdAt().toLocalDate(),
            about.createdAt().toLocalTime(),
            about.accepted() ? "A" : "R",
            about.accepted() ? "000" : "022");
    return Outgoing.of(
        partner,
        "ta1",
        number,
        now,
        List.of(),
        out -> TaOne.write(out, Inquiries.envelope(partner, number, now), answer));
  }

  private Outgoing syntaxAnswer(
      Partner partner, List<SyntaxAnswer> payments, int number, int group, int set, Instant now) {
    List<Reading.Set> written = new ArrayList<>();
    for (int at = 0; at < payments.size(); at++) {
      written.add(
          new Reading.Set(
              group, "999", "%09d".formatted(set + at), ANSWER_VERSION, true, List.of()));
    }
    return Outgoing.of(
        partner,
        "999",
        number,
        now,
        written,
        out ->
            SyntaxAnswer.write(
                out, Inquiries.envelope(partner, number, now), group, set, payments));
  }
}
