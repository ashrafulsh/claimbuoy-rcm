package io.claimbuoy.payersim.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public record Decision(Bill bill, List<Line> lines) {

  public record Adjustment(String group, String reason, long cents) {}

  public record Line(Bill.Line line, long paidCents, List<Adjustment> adjustments) {
    public Line {
      adjustments = List.copyOf(adjustments);
    }
  }

  private static final BigDecimal COINSURANCE = new BigDecimal("0.20");
  private static final BigDecimal TOO_LITTLE = new BigDecimal("0.9174");
  private static final long DEDUCTIBLE = 2000;
  private static final String PATIENT = "PR";
  private static final String SHARE = "ZZ003";

  public Decision {
    lines = List.copyOf(lines);
  }

  public static Decision on(Bill bill, List<Long> allowed) {
    int scenario = Scenario.of(bill.memberId());
    long deductible = scenario == Scenario.DEDUCTIBLE ? DEDUCTIBLE : 0;
    List<Line> lines = new ArrayList<>();
    for (int at = 0; at < bill.lines().size(); at++) {
      Bill.Line line = bill.lines().get(at);
      long price = allowed.get(at);
      boolean isSecond = at == 1;
      Line decided =
          switch (scenario) {
            case Scenario.NO_AUTHORIZATION -> denied(line, "ZZ010");
            case Scenario.FILED_LATE -> denied(line, "ZZ011");
            case Scenario.DUPLICATE -> denied(line, "ZZ012");
            case Scenario.DEDUCTIBLE -> paid(line, price, "ZZ002", Math.min(deductible, price));
            case Scenario.PAYS_TOO_LITTLE ->
                paid(
                    line,
                    PriceBook.cents(BigDecimal.valueOf(price, 2).multiply(TOO_LITTLE)),
                    "",
                    0);
            case Scenario.ALL_TO_THE_PATIENT -> paid(line, price, "ZZ002", price);
            case Scenario.GIVES_LESS -> isSecond ? denied(line, "ZZ015") : shared(line, price);
            case Scenario.BUNDLES -> isSecond ? denied(line, "ZZ013") : shared(line, price);
            default -> shared(line, price);
          };
      if (scenario == Scenario.DEDUCTIBLE) {
        deductible -=
            decided.adjustments().stream()
                .filter(one -> one.group().equals(PATIENT))
                .mapToLong(Adjustment::cents)
                .sum();
      }
      lines.add(decided);
    }
    return new Decision(bill, lines);
  }

  public Decision part(int from, int until) {
    return new Decision(bill, lines.subList(from, until));
  }

  public Decision reversed() {
    return new Decision(
        bill,
        lines.stream()
            .map(
                one ->
                    new Line(
                        new Bill.Line(
                            one.line().code(),
                            one.line().modifiers(),
                            -one.line().chargeCents(),
                            one.line().units(),
                            one.line().day(),
                            one.line().reference()),
                        -one.paidCents(),
                        one.adjustments().stream()
                            .map(part -> new Adjustment(part.group(), part.reason(), -part.cents()))
                            .toList()))
            .toList());
  }

  public Decision corrected() {
    boolean takesAll = Scenario.of(bill.memberId()) == Scenario.TAKES_BACK_LATER;
    return new Decision(
        bill,
        lines.stream()
            .map(one -> moved(one, takesAll ? one.paidCents() : one.paidCents() / 4))
            .toList());
  }

  private static Line moved(Line one, long toThePatient) {
    List<Adjustment> adjustments = new ArrayList<>();
    long share = toThePatient;
    for (Adjustment part : one.adjustments()) {
      if (part.group().equals(PATIENT) && part.reason().equals(SHARE)) {
        share += part.cents();
      } else {
        adjustments.add(part);
      }
    }
    adjustments.add(new Adjustment(PATIENT, SHARE, share));
    return paid(one.line(), one.paidCents() - toThePatient, adjustments);
  }

  public long paidCents() {
    return lines.stream().mapToLong(Line::paidCents).sum();
  }

  public long chargeCents() {
    return lines.stream().mapToLong(one -> one.line().chargeCents()).sum();
  }

  public long patientCents() {
    return lines.stream()
        .flatMap(one -> one.adjustments().stream())
        .filter(one -> one.group().equals(PATIENT))
        .mapToLong(Adjustment::cents)
        .sum();
  }

  public String status() {
    if (chargeCents() < 0) {
      return "22";
    }
    if (paidCents() == 0 && patientCents() == 0) {
      return "4";
    }
    return switch (bill.order()) {
      case "S" -> "2";
      case "T" -> "3";
      default -> "1";
    };
  }

  private static Line denied(Bill.Line line, String reason) {
    return paid(line, 0, List.of(new Adjustment("CO", reason, line.chargeCents())));
  }

  private static Line shared(Bill.Line line, long allowed) {
    return paid(
        line,
        allowed,
        SHARE,
        PriceBook.cents(BigDecimal.valueOf(allowed, 2).multiply(COINSURANCE)));
  }

  private static Line paid(Bill.Line line, long allowed, String reason, long patient) {
    return paid(
        line,
        allowed - patient,
        List.of(
            new Adjustment("CO", "ZZ001", line.chargeCents() - allowed),
            new Adjustment(PATIENT, reason, patient)));
  }

  private static Line paid(Bill.Line line, long paid, List<Adjustment> adjustments) {
    return new Line(line, paid, adjustments.stream().filter(one -> one.cents() != 0).toList());
  }
}
