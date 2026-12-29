package io.claimbuoy.ledger.domain.posting;

import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;

public final class Reversal {

  private static final String PATIENT = "PR";

  public enum Match {
    SAME,
    WITHOUT_PATIENT_PART,
    OTHER
  }

  public record Original(
      UUID id, boolean isParked, boolean isBefore, boolean isSameFile, boolean isSameNumber) {}

  private record Code(String group, String reason) {}

  private record Place(Account account, Dimensions about) {}

  private Reversal() {}

  public static Optional<Original> pick(List<Original> newestFirst, boolean hasNewDecision) {
    List<Original> before = newestFirst.stream().filter(Original::isBefore).toList();
    List<Original> sameNumber = before.stream().filter(Original::isSameNumber).toList();
    List<Original> found = sameNumber.isEmpty() ? before : sameNumber;
    Optional<Original> replaced =
        hasNewDecision
            ? first(found, one -> !one.isParked() && !one.isSameFile())
            : Optional.empty();
    return replaced
        .or(() -> first(found, Original::isParked))
        .or(() -> first(found, one -> !one.isParked()));
  }

  private static Optional<Original> first(List<Original> found, Predicate<Original> wanted) {
    return found.stream().filter(wanted).findFirst();
  }

  public static Match compare(PaidClaim reversal, PaidClaim original) {
    if (reversal.chargeCents() != -original.chargeCents()
        || reversal.paidCents() != -original.paidCents()
        || reversal.lines().size() != original.lines().size()
        || !IntStream.range(0, reversal.lines().size())
            .allMatch(at -> isOpposite(reversal.lines().get(at), original.lines().get(at)))) {
      return Match.OTHER;
    }
    if (isOpposite(reversal, original, code -> true)) {
      return Match.SAME;
    }
    boolean isWithoutPatientPart =
        reversal.all().allMatch(one -> one.amountCents() == 0 || !one.group().equals(PATIENT))
            && isOpposite(reversal, original, code -> !code.group().equals(PATIENT));
    return isWithoutPatientPart ? Match.WITHOUT_PATIENT_PART : Match.OTHER;
  }

  private static boolean isOpposite(PaidLine back, PaidLine line) {
    return back.chargeCents() == -line.chargeCents()
        && back.paidCents() == -line.paidCents()
        && back.code().equals(line.code());
  }

  private static boolean isOpposite(
      PaidClaim reversal, PaidClaim original, Predicate<Code> counted) {
    return isOpposite(reversal.adjustments(), original.adjustments(), counted)
        && IntStream.range(0, reversal.lines().size())
            .allMatch(
                at ->
                    isOpposite(
                        reversal.lines().get(at).adjustments(),
                        original.lines().get(at).adjustments(),
                        counted));
  }

  private static boolean isOpposite(
      List<Adjustment> back, List<Adjustment> all, Predicate<Code> counted) {
    Map<Code, Long> left = new HashMap<>();
    for (List<Adjustment> side : List.of(back, all)) {
      for (Adjustment one : side) {
        left.merge(new Code(one.group(), one.reason()), one.amountCents(), Math::addExact);
      }
    }
    return left.entrySet().stream()
        .allMatch(one -> one.getValue() == 0 || !counted.test(one.getKey()));
  }

  public static List<JournalLine> mirror(List<JournalLine> booked, Account cash, UUID remittance) {
    return opposite(
        booked,
        account ->
            account == Account.ERA_CLEARING || account == Account.UNAPPLIED_INSURANCE
                ? cash
                : account,
        remittance);
  }

  public static List<JournalLine> whole(List<JournalLine> booked, UUID remittance) {
    return opposite(booked, account -> account, remittance);
  }

  private static List<JournalLine> opposite(
      List<JournalLine> booked, UnaryOperator<Account> place, UUID remittance) {
    Map<Place, Long> sums = new LinkedHashMap<>();
    for (JournalLine line : booked) {
      Dimensions about = line.about();
      sums.merge(
          new Place(
              place.apply(line.account()),
              new Dimensions(
                  about.chargeLine(),
                  about.encounter(),
                  about.claim(),
                  about.payer(),
                  about.patientAccount(),
                  remittance,
                  about.serviceDate())),
          line.cents(),
          Math::addExact);
    }
    return sums.entrySet().stream()
        .filter(one -> one.getValue() != 0)
        .map(one -> new JournalLine(one.getKey().account(), -one.getValue(), one.getKey().about()))
        .toList();
  }
}
