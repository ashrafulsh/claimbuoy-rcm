package io.claimbuoy.payersim.application;

import static java.nio.charset.StandardCharsets.US_ASCII;

import io.claimbuoy.payersim.application.DebtStore.Announced;
import io.claimbuoy.payersim.application.DebtStore.Debt;
import io.claimbuoy.payersim.application.Mailbox.Later;
import io.claimbuoy.payersim.domain.Answers.Checked;
import io.claimbuoy.payersim.domain.Bill;
import io.claimbuoy.payersim.domain.Decision;
import io.claimbuoy.payersim.domain.PriceBook;
import io.claimbuoy.payersim.domain.RemitReply;
import io.claimbuoy.payersim.domain.RemitReply.Entry;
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
import java.util.UUID;
import java.util.stream.Collectors;

public class Adjudication {

  private static final long WRONG_BY = 1000;
  private static final Duration SECOND_THOUGHTS = Duration.ofDays(14);
  private static final String CARRIED = "FB";
  private static final String TAKEN_BACK = "WO";

  private final Mailbox mailbox;
  private final DebtStore debts;
  private final PriceBook prices;
  private final Duration payAfter;
  private final Clock clock;

  public Adjudication(
      Mailbox mailbox, DebtStore debts, PriceBook prices, Duration payAfter, Clock clock) {
    this.mailbox = mailbox;
    this.debts = debts;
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
    List<Settled> changed = new ArrayList<>();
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
        case Scenario.CORRECTS, Scenario.TAKES_BACK_LATER -> {
          together(normal, decision, number);
          changed.add(new Settled(decision, number));
        }
        default -> together(normal, decision, number);
      }
    }
    List<Payment> first = normal.isEmpty() ? new ArrayList<>() : collecting(partner, normal);
    first.addAll(wrong);
    send(partner, sent, first, 1);
    send(partner, sent, rest, 1);
    send(partner, sent, twice, 2);
    if (!changed.isEmpty()) {
      thinkAgain(partner, sent, changed);
    }
  }

  private List<Payment> collecting(String partner, Map<List<String>, List<Settled>> normal) {
    List<Announced> open = debts.announced(partner);
    List<UUID> collected = new ArrayList<>();
    List<Payment> payments = new ArrayList<>();
    normal.forEach(
        (whose, claims) -> {
          long left = new Payment(claims, 0, List.of()).claimCents();
          List<Entry> entries = new ArrayList<>();
          for (Announced one : open) {
            Debt debt = one.debt();
            if (whose.equals(List.of(debt.payer(), debt.npi())) && debt.cents() <= left) {
              left -= debt.cents();
              entries.add(new Entry(debt.reason(), debt.reference(), debt.cents()));
              collected.add(one.id());
            }
          }
          payments.add(new Payment(claims, 0, entries));
        });
    if (!collected.isEmpty()) {
      debts.collected(collected);
    }
    return payments;
  }

  private void thinkAgain(String partner, SentEnvelope sent, List<Settled> changed) {
    int number = mailbox.nextControlNumber();
    List<Payment> payments = new ArrayList<>();
    List<Debt> owed = new ArrayList<>();
    for (Settled one : changed) {
      Decision before = one.decision();
      Bill bill = before.bill();
      List<Settled> claims =
          List.of(
              new Settled(before.reversed(), one.payerNumber()),
              new Settled(before.corrected(), one.payerNumber()));
      long less = -new Payment(claims, 0, List.of()).claimCents();
      boolean isCarried = Scenario.of(bill.memberId()) == Scenario.CORRECTS;
      String reason = isCarried ? CARRIED : TAKEN_BACK;
      String reference =
          isCarried ? RemitReply.trace(number, payments.size() + 1) : one.payerNumber();
      if (less > 0) {
        owed.add(new Debt(bill.payer(), bill.npi(), reason, reference, less));
      }
      payments.add(
          new Payment(
              claims, 0, less > 0 ? List.of(new Entry(reason, reference, -less)) : List.of()));
    }
    UUID answer = mailbox.answerLater(partner, later(sent, payments, number, SECOND_THOUGHTS));
    if (!owed.isEmpty()) {
      debts.announce(partner, answer, owed);
    }
  }

  private static Payment alone(Decision decision, String number, long tooMuch) {
    return new Payment(List.of(new Settled(decision, number)), tooMuch, List.of());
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
    Later answer = later(sent, payments, number, payAfter);
    for (int time = 0; time < times; time++) {
      mailbox.answerLater(partner, answer);
    }
  }

  private Later later(SentEnvelope sent, List<Payment> payments, int number, Duration after) {
    LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    return new Later(
        "REMITTANCE",
        clock.instant().plus(after),
        "835-%09d.txt".formatted(number),
        RemitReply.to(sent, payments, number, now).getBytes(US_ASCII));
  }
}
