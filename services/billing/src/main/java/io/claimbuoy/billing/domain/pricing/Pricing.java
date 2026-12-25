package io.claimbuoy.billing.domain.pricing;

import static java.util.stream.Collectors.groupingBy;

import io.claimbuoy.billing.domain.pricing.PriceStep.Kind;
import io.claimbuoy.billing.domain.pricing.PricedLine.NoPrice;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class Pricing {

  private static final Comparator<Draft> HIGHEST_FIRST =
      Comparator.<Draft, BigDecimal>comparing(draft -> draft.amount)
          .reversed()
          .thenComparingInt(draft -> draft.line.number());

  private static final class Draft {
    private final PriceLine line;
    private final List<PriceStep> steps = new ArrayList<>();
    private Term term;
    private BigDecimal amount;
    private NoPrice reason;

    Draft(PriceLine line) {
      this.line = line;
    }

    void step(Kind kind, String result, String... inputs) {
      steps.add(new PriceStep(kind, List.of(inputs), result));
    }

    void multiply(Kind kind, String more, BigDecimal... factors) {
      amount = List.of(factors).stream().reduce(BigDecimal.ONE, BigDecimal::multiply);
      List<String> inputs = new ArrayList<>(List.of(factors).stream().map(Pricing::plain).toList());
      if (more != null) {
        inputs.add(more);
      }
      steps.add(new PriceStep(kind, inputs, plain(amount)));
    }
  }

  private Pricing() {}

  public static List<PricedLine> price(PriceTerms terms, List<Fee> fees, List<PriceLine> lines) {
    if (terms == null) {
      return lines.stream()
          .map(line -> new PricedLine(line.number(), null, NoPrice.NO_CONTRACT, List.of()))
          .toList();
    }
    Map<String, List<Fee>> byCode = fees.stream().collect(groupingBy(Fee::code));
    List<Draft> drafts = lines.stream().map(line -> begin(terms, byCode, line)).toList();
    reduce(terms, drafts);
    return drafts.stream().map(Pricing::end).toList();
  }

  private static Draft begin(PriceTerms terms, Map<String, List<Fee>> fees, PriceLine line) {
    Draft draft = new Draft(line);
    draft.step(
        Kind.CONTRACT,
        null,
        terms.name(),
        Integer.toString(terms.version()),
        terms.contract().toString());
    Optional<Term> found = terms.termFor(line.code());
    if (found.isEmpty()) {
      draft.reason = NoPrice.NO_TERM;
      return draft;
    }
    draft.term = found.get();
    String priority = Integer.toString(draft.term.priority());
    BigDecimal units = BigDecimal.valueOf(line.units());
    switch (draft.term.method()) {
      case Method.FeeSchedule(var schedule, var percent) -> {
        draft.step(Kind.TERM, null, priority, "FEE_SCHEDULE", plain(percent), schedule.toString());
        Fee.mostExact(fees.getOrDefault(line.code(), List.of()), schedule, line)
            .ifPresentOrElse(
                fee -> {
                  draft.step(Kind.FEE, money(fee.cents()), fee.code(), fee.modifier(), fee.place());
                  draft.multiply(Kind.BASE, null, dollars(fee.cents()), factor(percent), units);
                },
                () -> draft.reason = NoPrice.NO_FEE);
      }
      case Method.PercentOfCharge(var percent) -> {
        draft.step(Kind.TERM, null, priority, "PERCENT_OF_CHARGE", plain(percent));
        draft.multiply(Kind.BASE, null, dollars(line.chargeCents()), factor(percent));
      }
      case Method.Flat(var cents) -> {
        draft.step(Kind.TERM, null, priority, "FLAT", money(cents));
        draft.multiply(Kind.BASE, null, dollars(cents), units);
      }
    }
    return draft;
  }

  private static void reduce(PriceTerms terms, List<Draft> drafts) {
    Map<String, Integer> ranks = new HashMap<>();
    drafts.stream()
        .filter(draft -> draft.reason == null && draft.term.reducedTogether() != null)
        .sorted(HIGHEST_FIRST)
        .forEachOrdered(
            draft -> {
              int rank = ranks.merge(draft.term.reducedTogether(), 1, Integer::sum);
              draft.multiply(
                  Kind.REDUCTION,
                  Integer.toString(rank),
                  draft.amount,
                  factor(terms.reductionAt(rank - 1)));
            });
  }

  private static PricedLine end(Draft draft) {
    if (draft.reason != null) {
      return new PricedLine(draft.line.number(), null, draft.reason, draft.steps);
    }
    long cents = draft.amount.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    draft.step(Kind.ROUNDED, money(cents), plain(draft.amount));
    if (draft.term.lesserOfCharge()) {
      long charge = draft.line.chargeCents();
      long lower = Math.min(cents, charge);
      draft.step(Kind.CHARGE, money(lower), money(charge), money(cents));
      cents = lower;
    }
    return new PricedLine(draft.line.number(), cents, null, draft.steps);
  }

  private static BigDecimal dollars(long cents) {
    return BigDecimal.valueOf(cents, 2);
  }

  private static BigDecimal factor(BigDecimal percent) {
    return percent.movePointLeft(2);
  }

  private static String money(long cents) {
    return dollars(cents).toPlainString();
  }

  private static String plain(BigDecimal number) {
    return number.stripTrailingZeros().toPlainString();
  }
}
