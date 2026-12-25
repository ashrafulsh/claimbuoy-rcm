package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ContractStore.InForce;
import io.claimbuoy.billing.domain.pricing.Fee;
import io.claimbuoy.billing.domain.pricing.PriceLine;
import io.claimbuoy.billing.domain.pricing.PricedLine;
import io.claimbuoy.billing.domain.pricing.PricedLine.NoPrice;
import io.claimbuoy.billing.domain.pricing.Pricing;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Faults;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.transaction.support.TransactionOperations;

@NotAudited(because = "it only reads")
public class Prices {

  public record WantedLine(
      String code, List<String> modifiers, String place, Integer units, Long chargeCents) {}

  public record Quote(UUID contract, List<PricedLine> lines) {}

  private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9.-]{0,19}");
  private static final Pattern PAIR = Pattern.compile("[A-Z0-9]{2}");
  private static final int MOST_LINES = 100;
  private static final int MOST_MODIFIERS = 4;

  private final ContractStore contracts;
  private final FeeScheduleStore schedules;
  private final PriceCache cache;
  private final Consumer<NoPrice> missing;
  private final TransactionOperations transaction;

  public Prices(
      ContractStore contracts,
      FeeScheduleStore schedules,
      PriceCache cache,
      Consumer<NoPrice> missing,
      TransactionOperations transaction) {
    this.contracts = contracts;
    this.schedules = schedules;
    this.cache = cache;
    this.missing = missing;
    this.transaction = transaction;
  }

  public Quote quote(UUID practice, UUID payer, LocalDate day, List<WantedLine> wanted) {
    return price(practice, payer, day, checked(practice, payer, day, wanted));
  }

  private Quote price(UUID practice, UUID payer, LocalDate day, List<PriceLine> lines) {
    InForce found =
        transaction.execute(status -> contracts.inForce(practice, payer, day).orElse(null));
    List<PricedLine> priced =
        found == null
            ? Pricing.price(null, List.of(), lines)
            : Pricing.price(found.terms(), fees(found, lines), lines);
    priced.stream().map(PricedLine::reason).filter(Objects::nonNull).forEach(missing);
    return new Quote(found == null ? null : found.terms().contract(), priced);
  }

  private List<Fee> fees(InForce found, List<PriceLine> lines) {
    Set<UUID> all = found.terms().schedules();
    if (all.isEmpty()) {
      return List.of();
    }
    return cache
        .of(
            found.terms().contract(),
            found.terms().version(),
            lines.stream().map(PriceLine::code).collect(Collectors.toSet()),
            codes -> transaction.execute(status -> schedules.fees(all, codes)))
        .stream()
        .filter(fee -> found.schedules().contains(fee.schedule()))
        .toList();
  }

  private static List<PriceLine> checked(
      UUID practice, UUID payer, LocalDate day, List<WantedLine> wanted) {
    Faults faults =
        new Faults()
            .unless(practice != null, "#/practiceId", "Choose a practice.")
            .unless(payer != null, "#/payerId", "Choose a payer.")
            .unless(day != null, "#/serviceDate", "Choose the date of service.")
            .unless(
                wanted != null
                    && !wanted.isEmpty()
                    && wanted.size() <= MOST_LINES
                    && wanted.stream().allMatch(Objects::nonNull),
                "#/lines",
                "Send 1 to 100 lines.");
    faults.raise();
    for (int at = 0; at < wanted.size(); at++) {
      check(faults, "#/lines/" + at, wanted.get(at));
    }
    faults.raise();
    List<PriceLine> lines = new ArrayList<>();
    for (WantedLine line : wanted) {
      lines.add(
          new PriceLine(
              lines.size() + 1,
              line.code(),
              line.modifiers(),
              Objects.requireNonNullElse(line.place(), ""),
              line.units(),
              line.chargeCents()));
    }
    return lines;
  }

  private static void check(Faults faults, String at, WantedLine line) {
    faults
        .matches(
            line.code(),
            CODE,
            at + "/code",
            "Write 1 to 20 capital letters, digits, dots or dashes.")
        .unless(
            line.modifiers() != null
                && line.modifiers().size() <= MOST_MODIFIERS
                && line.modifiers().stream().allMatch(Prices::isPair),
            at + "/modifiers",
            "Send up to 4 modifiers of 2 capital letters or digits.")
        .unless(
            line.place() == null || isPair(line.place()),
            at + "/placeOfService",
            "Write 2 capital letters or digits, or leave it empty.")
        .unless(
            line.units() != null && line.units() >= 1 && line.units() <= PriceLine.MOST_UNITS,
            at + "/units",
            "Write a whole number from 1 to 9999.")
        .unless(
            line.chargeCents() != null
                && line.chargeCents() >= 0
                && line.chargeCents() <= PriceLine.MOST_CENTS,
            at + "/chargeCents",
            "Write an amount from 0 to 99999999.99.");
  }

  private static boolean isPair(String text) {
    return text != null && PAIR.matcher(text).matches();
  }
}
