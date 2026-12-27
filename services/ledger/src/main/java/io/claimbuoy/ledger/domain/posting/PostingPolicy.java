package io.claimbuoy.ledger.domain.posting;

import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import io.claimbuoy.ledger.domain.posting.Role.Part;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

public final class PostingPolicy {

  public sealed interface Outcome {}

  public record Booked(List<JournalLine> lines, List<Decided> decisions) implements Outcome {
    public Booked {
      lines = List.copyOf(lines);
      decisions = List.copyOf(decisions);
    }
  }

  public record Parked(Reason reason, List<String> codes) implements Outcome {
    public Parked {
      codes = List.copyOf(codes);
    }
  }

  public record Decided(
      OurLine line,
      long paidCents,
      long contractCents,
      long governmentCents,
      long patientCents,
      long deniedCents,
      List<String> deniedCodes,
      List<Adjustment> adjustments) {

    public Decided {
      deniedCodes = List.copyOf(deniedCodes);
      adjustments = List.copyOf(adjustments);
    }

    long closedCents() {
      return Stream.of(paidCents, contractCents, governmentCents, patientCents)
          .reduce(0L, Math::addExact);
    }
  }

  private PostingPolicy() {}

  public static Outcome decide(
      PaidClaim paid, OurClaim ours, RoleMap roles, Account cash, UUID remittance) {
    if (paid.isReversal()) {
      return parked(Reason.REVERSAL);
    }
    if (ours == null) {
      return parked(Reason.CLAIM_NOT_FOUND);
    }
    List<OurLine> lines = LineMatch.of(paid.lines(), ours.lines()).orElse(List.of());
    if (lines.isEmpty()) {
      return parked(Reason.LINE_NOT_FOUND);
    }
    if (paid.held() || paid.paidCents() < 0 || !paid.addsUp()) {
      return parked(Reason.HELD_BY_CHECK);
    }
    if (IntStream.range(0, lines.size())
        .anyMatch(at -> lines.get(at).chargeCents() != paid.lines().get(at).chargeCents())) {
      return parked(Reason.CHARGE_DIFFERS);
    }
    for (Role waiting : List.of(Role.UNMAPPED, Role.PRIOR_PAYER)) {
      List<String> codes = codes(paid.all(), ours.payer(), roles, waiting);
      if (!codes.isEmpty()) {
        return new Parked(
            waiting == Role.UNMAPPED ? Reason.UNMAPPED_CODE : Reason.PRIOR_PAYER, codes);
      }
    }
    if (lines.stream().anyMatch(OurLine::decided)) {
      return parked(Reason.ALREADY_DECIDED);
    }
    List<Decided> decisions = decisions(paid, lines, ours.payer(), roles);
    if (paid.lines().stream().anyMatch(line -> line.paidCents() < 0)
        || decisions.stream().anyMatch(line -> line.patientCents() < 0 || line.closedCents() < 0)) {
      return parked(Reason.HELD_BY_CHECK);
    }
    if (decisions.stream().anyMatch(one -> one.closedCents() > one.line().openCents())) {
      return parked(Reason.WOULD_OVERPAY);
    }
    return book(decisions, ours, cash, remittance);
  }

  static Booked book(List<Decided> decisions, OurClaim ours, Account cash, UUID remittance) {
    return new Booked(
        decisions.stream().flatMap(one -> entry(one, ours, cash, remittance)).toList(), decisions);
  }

  public static List<Decided> figures(PaidClaim paid, OurClaim ours, RoleMap roles) {
    List<OurLine> lines = LineMatch.of(paid.lines(), ours.lines()).orElse(List.of());
    try {
      return lines.isEmpty() ? List.of() : decisions(paid, lines, ours.payer(), roles);
    } catch (ArithmeticException tooLarge) {
      return List.of();
    }
  }

  public static Booked onlyPaid(PaidClaim paid, OurClaim ours, RoleMap roles, UUID remittance) {
    return book(
        figures(paid, ours, roles).stream()
            .map(
                one ->
                    new Decided(
                        one.line(), one.paidCents(), 0, 0, 0, 0, List.of(), one.adjustments()))
            .toList(),
        ours,
        Account.UNAPPLIED_INSURANCE,
        remittance);
  }

  private static Parked parked(Reason reason) {
    return new Parked(reason, List.of());
  }

  private static List<String> codes(
      Stream<Adjustment> adjustments, UUID payer, RoleMap roles, Role wanted) {
    return adjustments
        .filter(one -> one.amountCents() != 0)
        .filter(one -> roles.of(payer, one.group(), one.reason()) == wanted)
        .map(Adjustment::code)
        .distinct()
        .toList();
  }

  private static List<Decided> decisions(
      PaidClaim paid, List<OurLine> lines, UUID payer, RoleMap roles) {
    List<Long> charges = lines.stream().map(OurLine::chargeCents).toList();
    List<List<Adjustment>> shares = new ArrayList<>();
    lines.forEach(line -> shares.add(new ArrayList<>()));
    for (Adjustment whole : paid.adjustments()) {
      List<Long> parts = Spread.over(whole.amountCents(), charges);
      for (int at = 0; at < parts.size(); at++) {
        shares.get(at).add(new Adjustment(whole.group(), whole.reason(), parts.get(at)));
      }
    }
    return IntStream.range(0, lines.size())
        .mapToObj(at -> decided(paid.lines().get(at), lines.get(at), shares.get(at), payer, roles))
        .toList();
  }

  private static Decided decided(
      PaidLine paid, OurLine line, List<Adjustment> shares, UUID payer, RoleMap roles) {
    Map<Part, Long> parts = new EnumMap<>(Part.class);
    List<Adjustment> all = Stream.concat(paid.adjustments().stream(), shares.stream()).toList();
    for (Adjustment one : all) {
      if (one.amountCents() != 0) {
        parts.merge(
            roles.of(payer, one.group(), one.reason()).part(), one.amountCents(), Math::addExact);
      }
    }
    long cash =
        shares.stream()
            .mapToLong(Adjustment::amountCents)
            .reduce(paid.paidCents(), Math::subtractExact);
    return new Decided(
        line,
        cash,
        parts.getOrDefault(Part.CONTRACT, 0L),
        parts.getOrDefault(Part.GOVERNMENT, 0L),
        parts.getOrDefault(Part.PATIENT, 0L),
        parts.getOrDefault(Part.DENIED, 0L),
        codes(all.stream(), payer, roles, Role.DENIAL),
        paid.adjustments());
  }

  private static Stream<JournalLine> entry(
      Decided one, OurClaim ours, Account cash, UUID remittance) {
    Dimensions about =
        new Dimensions(
            one.line().chargeLine(),
            ours.encounter(),
            ours.id(),
            ours.payer(),
            ours.patientAccount(),
            remittance,
            one.line().serviceDate());
    return Stream.of(
            Map.entry(cash, one.paidCents()),
            Map.entry(Account.CONTRACTUAL, one.contractCents()),
            Map.entry(Account.GOVERNMENT_REDUCTION, one.governmentCents()),
            Map.entry(Account.AR_PATIENT, one.patientCents()),
            Map.entry(Account.AR_INSURANCE, -one.closedCents()))
        .filter(part -> part.getValue() != 0)
        .map(part -> new JournalLine(part.getKey(), part.getValue(), about));
  }
}
