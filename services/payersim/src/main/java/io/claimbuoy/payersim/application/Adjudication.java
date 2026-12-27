package io.claimbuoy.payersim.application;

import static java.nio.charset.StandardCharsets.US_ASCII;

import io.claimbuoy.payersim.application.Mailbox.Later;
import io.claimbuoy.payersim.domain.Answers.Checked;
import io.claimbuoy.payersim.domain.Bill;
import io.claimbuoy.payersim.domain.Decision;
import io.claimbuoy.payersim.domain.PriceBook;
import io.claimbuoy.payersim.domain.RemitReply;
import io.claimbuoy.payersim.domain.RemitReply.Payment;
import io.claimbuoy.payersim.domain.RemitReply.Settled;
import io.claimbuoy.payersim.domain.Scenario;
import io.claimbuoy.payersim.domain.SentEnvelope;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class Adjudication {

  private static final long WRONG_BY = 1000;

  private final Mailbox mailbox;
  private final PriceBook prices;
  private final Duration payAfter;
  private final Clock clock;

  public Adjudication(Mailbox mailbox, PriceBook prices, Duration payAfter, Clock clock) {
    this.mailbox = mailbox;
    this.prices = prices;
    this.payAfter = payAfter;
    this.clock = clock;
  }

  void pay(String partner, SentEnvelope sent, byte[] body, List<Checked> checked) {
    Map<String, String> taken =
        checked.stream()
            .filter(one -> !one.isRefused())
            .collect(Collectors.toMap(Checked::pcn, Checked::payerNumber, (one, other) -> one));
    Map<List<String>, List<Settled>> normal = new LinkedHashMap<>();
    List<Payment> wrong = new ArrayList<>();
    List<Payment> twice = new ArrayList<>();
    List<Payment> rest = new ArrayList<>();
    for (Bill bill : Bill.read(body)) {
      String number = taken.get(bill.pcn());
      if (number == null) {
        continue;
      }
      Decision decision = Decision.on(bill, prices.allowed(bill));
      int lines = decision.lines().size();
      switch (Scenario.of(bill.memberId())) {
        case Scenario.DOES_NOT_BALANCE -> wrong.add(alone(decision, number, WRONG_BY));
        case Scenario.SENDS_TWICE -> twice.add(alone(decision, number, 0));
        case Scenario.SPLITS -> {
          int half = (lines + 1) / 2;
          together(normal, decision.part(0, half), number);
          if (half < lines) {
            rest.add(alone(decision.part(half, lines), number, 0));
          }
        }
        default -> together(normal, decision, number);
      }
    }
    List<Payment> first =
        new ArrayList<>(normal.values().stream().map(claims -> new Payment(claims, 0)).toList());
    first.addAll(wrong);
    send(partner, sent, first, 1);
    send(partner, sent, rest, 1);
    send(partner, sent, twice, 2);
  }

  private static Payment alone(Decision decision, String number, long tooMuch) {
    return new Payment(List.of(new Settled(decision, number)), tooMuch);
  }

  private static void together(
      Map<List<String>, List<Settled>> payments, Decision decision, String number) {
    payments
        .computeIfAbsent(
            List.of(decision.bill().payer(), decision.bill().npi()), key -> new ArrayList<>())
        .add(new Settled(decision, number));
  }

  private void send(String partner, SentEnvelope sent, List<Payment> payments, int times) {
    if (payments.isEmpty()) {
      return;
    }
    int number = mailbox.nextControlNumber();
    LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    byte[] body = RemitReply.to(sent, payments, number, now).getBytes(US_ASCII);
    for (int time = 0; time < times; time++) {
      mailbox.answerLater(
          partner,
          new Later(
              "REMITTANCE",
              clock.instant().plus(payAfter),
              "835-%09d.txt".formatted(number),
              body));
    }
  }
}
