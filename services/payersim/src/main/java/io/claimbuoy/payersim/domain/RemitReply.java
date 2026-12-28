package io.claimbuoy.payersim.domain;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class RemitReply {

  private static final String VERSION = "005010X221A1";

  public record Settled(Decision decision, String payerNumber) {}

  public record Entry(String reason, String reference, long cents) {}

  public record Payment(List<Settled> claims, long tooMuchCents, List<Entry> entries) {
    public Payment {
      claims = List.copyOf(claims);
      entries = List.copyOf(entries);
    }

    public long claimCents() {
      return claims.stream().mapToLong(one -> one.decision().paidCents()).sum();
    }

    private long paidCents() {
      return claimCents() + tooMuchCents - entries.stream().mapToLong(Entry::cents).sum();
    }
  }

  private RemitReply() {}

  public static String trace(int controlNumber, int number) {
    return "ZZT%09d%04d".formatted(controlNumber, number);
  }

  public static String to(
      SentEnvelope sent, List<Payment> payments, int controlNumber, LocalDateTime now) {
    String day = now.toLocalDate().toString().replace("-", "");
    List<String> segments = new ArrayList<>();
    segments.add(
        "GS*HP*%s*%s*%s*1*X*%s"
            .formatted(sent.receiver(), sent.sender(), Answers.LONG.format(now), VERSION));
    for (int number = 1; number <= payments.size(); number++) {
      List<String> set = payment(payments.get(number - 1), controlNumber, number, day);
      segments.addAll(set);
      segments.add("SE*%d*%04d".formatted(set.size() + 1, number));
    }
    segments.add("GE*%d*1".formatted(payments.size()));
    return Answers.interchange(sent.receiver(), sent.sender(), controlNumber, now, 1, segments);
  }

  private static List<String> payment(Payment payment, int control, int number, String day) {
    Bill first = payment.claims().getFirst().decision().bill();
    List<String> set = new ArrayList<>();
    set.add("ST*835*%04d*%s".formatted(number, VERSION));
    set.add(
        "BPR*I*%s*C*ACH*CCP*01*999999999*DA*123*1009999999**01*999999999*DA*1*%s"
            .formatted(Answers.dollars(payment.paidCents()), day));
    set.add("TRN*1*%s*1009999999".formatted(trace(control, number)));
    set.add("N1*PR*" + first.payerName());
    set.add("REF*2U*" + first.payer());
    set.add("N1*PE*%s*XX*%s".formatted(first.practice(), first.npi()));
    set.add("LX*1");
    payment.claims().forEach(one -> claim(set, one));
    payment
        .entries()
        .forEach(
            one ->
                set.add(
                    "PLB*%s*%s1231*%s:%s*%s"
                        .formatted(
                            first.npi(),
                            day.substring(0, 4),
                            one.reason(),
                            one.reference(),
                            Answers.dollars(one.cents()))));
    return set;
  }

  private static void claim(List<String> set, Settled settled) {
    Decision decision = settled.decision();
    Bill bill = decision.bill();
    set.add(
        "CLP*%s*%s*%s*%s*%s*12*%s"
            .formatted(
                bill.pcn(),
                decision.status(),
                Answers.dollars(decision.chargeCents()),
                Answers.dollars(decision.paidCents()),
                decision.patientCents() == 0 ? "" : Answers.dollars(decision.patientCents()),
                settled.payerNumber()));
    set.add(
        "NM1*QC*1*%s*%s****MI*%s".formatted(bill.lastName(), bill.firstName(), bill.memberId()));
    for (Decision.Line one : decision.lines()) {
      Bill.Line line = one.line();
      set.add(
          "SVC*HC:%s*%s*%s**%d"
              .formatted(
                  String.join(":", codes(line)),
                  Answers.dollars(line.chargeCents()),
                  Answers.dollars(one.paidCents()),
                  line.units()));
      if (!line.day().isEmpty()) {
        set.add("DTM*472*" + line.day());
      }
      one.adjustments()
          .forEach(
              adjustment ->
                  set.add(
                      String.format(
                          Locale.ROOT,
                          "CAS*%s*%s*%s",
                          adjustment.group(),
                          adjustment.reason(),
                          Answers.dollars(adjustment.cents()))));
      if (!line.reference().isEmpty()) {
        set.add("REF*6R*" + line.reference());
      }
    }
  }

  private static List<String> codes(Bill.Line line) {
    List<String> codes = new ArrayList<>(List.of(line.code()));
    codes.addAll(line.modifiers());
    return codes;
  }
}
