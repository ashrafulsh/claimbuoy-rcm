package io.claimbuoy.ledger.domain.posting;

import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;

final class Remits {

  static final UUID PAYER = UUID.randomUUID();
  static final UUID PATIENT_ACCOUNT = UUID.randomUUID();
  static final UUID ENCOUNTER = UUID.randomUUID();
  static final UUID CLAIM = UUID.randomUUID();
  static final LocalDate SERVED = LocalDate.of(2026, 12, 1);
  static final OurLine FIRST = ours(1, "ZZ101", 15_000);
  static final OurLine SECOND = ours(2, "ZZ102", 9_000);

  static final RoleMap ROLES =
      (payer, group, reason) ->
          switch (group + " " + reason) {
            case "CO ZZ001" -> Role.CONTRACTUAL;
            case "PR ZZ002" -> Role.PATIENT_DEDUCTIBLE;
            case "PR ZZ003" -> Role.PATIENT_COINSURANCE;
            case "CO ZZ010" -> Role.DENIAL;
            case "OA ZZ020" -> Role.PRIOR_PAYER;
            case "CO ZZ253" -> Role.SEQUESTRATION;
            default -> Role.UNMAPPED;
          };

  private Remits() {}

  static OurLine ours(int no, String code, long cents) {
    return new OurLine(
        UUID.randomUUID(), UUID.randomUUID(), no, code, List.of(), cents, cents, SERVED, false);
  }

  static OurClaim claim(OurLine... lines) {
    return new OurClaim(CLAIM, PAYER, ENCOUNTER, PATIENT_ACCOUNT, List.of(lines));
  }

  static Adjustment adjustment(String group, String reason, long cents) {
    return new Adjustment(group, reason, cents);
  }

  static PaidLine paid(OurLine line, long cents, Adjustment... adjustments) {
    return new PaidLine(
        line.no(),
        line.reference(),
        line.code(),
        line.modifiers(),
        line.chargeCents(),
        cents,
        List.of(adjustments));
  }

  static PaidClaim answer(PaidLine... lines) {
    return answer(List.of(), lines);
  }

  static PaidClaim answer(List<Adjustment> all, PaidLine... lines) {
    long paid =
        List.of(lines).stream().mapToLong(PaidLine::paidCents).sum()
            - all.stream().mapToLong(Adjustment::amountCents).sum();
    return answer("1", false, paid, all, lines);
  }

  static PaidClaim answer(
      String status, boolean held, long paid, List<Adjustment> all, PaidLine... lines) {
    long charged = LongStream.of(0).sum();
    for (PaidLine line : lines) {
      charged += line.chargeCents();
    }
    return new PaidClaim(
        "0123456789ABCDEFG", "PAYER-1", status, charged, paid, held, all, List.of(lines));
  }

  static PaidClaim back(PaidClaim claim) {
    return answer(
        "22",
        false,
        -claim.paidCents(),
        opposite(claim.adjustments()),
        claim.lines().stream()
            .map(
                line ->
                    new PaidLine(
                        line.lineNumber(),
                        line.lineRef(),
                        line.code(),
                        line.modifiers(),
                        -line.chargeCents(),
                        -line.paidCents(),
                        opposite(line.adjustments())))
            .toArray(PaidLine[]::new));
  }

  private static List<Adjustment> opposite(List<Adjustment> all) {
    return all.stream()
        .map(one -> adjustment(one.group(), one.reason(), -one.amountCents()))
        .toList();
  }

  static PaidClaim gv01() {
    return answer(
        paid(FIRST, 8_000, adjustment("CO", "ZZ001", 5_000), adjustment("PR", "ZZ003", 2_000)));
  }
}
