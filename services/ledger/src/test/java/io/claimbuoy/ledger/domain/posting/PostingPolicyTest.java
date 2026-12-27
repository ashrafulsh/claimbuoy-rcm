package io.claimbuoy.ledger.domain.posting;

import static io.claimbuoy.ledger.domain.posting.Remits.CLAIM;
import static io.claimbuoy.ledger.domain.posting.Remits.ENCOUNTER;
import static io.claimbuoy.ledger.domain.posting.Remits.FIRST;
import static io.claimbuoy.ledger.domain.posting.Remits.PATIENT_ACCOUNT;
import static io.claimbuoy.ledger.domain.posting.Remits.PAYER;
import static io.claimbuoy.ledger.domain.posting.Remits.ROLES;
import static io.claimbuoy.ledger.domain.posting.Remits.SECOND;
import static io.claimbuoy.ledger.domain.posting.Remits.SERVED;
import static io.claimbuoy.ledger.domain.posting.Remits.adjustment;
import static io.claimbuoy.ledger.domain.posting.Remits.answer;
import static io.claimbuoy.ledger.domain.posting.Remits.claim;
import static io.claimbuoy.ledger.domain.posting.Remits.gv01;
import static io.claimbuoy.ledger.domain.posting.Remits.paid;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Booked;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Outcome;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Parked;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PostingPolicyTest {

  private static final UUID REMITTANCE = UUID.randomUUID();

  @Test
  void gv01MovesTheChargeToCashContractAndPatient() {
    Booked booked = booked(gv01(), claim(FIRST));

    assertThat(amounts(booked))
        .containsExactly("1020 8000", "4100 5000", "1200 2000", "1100 -15000");
    assertThat(booked.lines())
        .extracting(JournalLine::about)
        .containsOnly(
            new Dimensions(
                FIRST.chargeLine(), ENCOUNTER, CLAIM, PAYER, PATIENT_ACCOUNT, REMITTANCE, SERVED));
    assertThat(booked.decisions())
        .containsExactly(
            new Decided(
                FIRST,
                8_000,
                5_000,
                0,
                2_000,
                0,
                List.of(),
                gv01().lines().getFirst().adjustments()));
  }

  @Test
  void gv02MakesOneEntryForTwoLines() {
    Booked booked =
        booked(
            answer(
                paid(
                    FIRST,
                    8_000,
                    adjustment("CO", "ZZ001", 5_000),
                    adjustment("PR", "ZZ002", 2_000)),
                paid(SECOND, 6_000, adjustment("CO", "ZZ001", 3_000))),
            claim(FIRST, SECOND));

    assertThat(amounts(booked))
        .containsExactly(
            "1020 8000",
            "4100 5000",
            "1200 2000",
            "1100 -15000",
            "1020 6000",
            "4100 3000",
            "1100 -9000");
  }

  @Test
  void gv03SpreadsAnAdjustmentOfTheWholeClaim() {
    Booked booked =
        booked(
            answer(
                List.of(adjustment("CO", "ZZ001", 1_000)),
                paid(
                    FIRST,
                    8_000,
                    adjustment("CO", "ZZ001", 5_000),
                    adjustment("PR", "ZZ003", 2_000)),
                paid(SECOND, 6_000, adjustment("CO", "ZZ001", 3_000))),
            claim(FIRST, SECOND));

    assertThat(amounts(booked))
        .containsExactly(
            "1020 7375",
            "4100 5625",
            "1200 2000",
            "1100 -15000",
            "1020 5625",
            "4100 3375",
            "1100 -9000");
  }

  @Test
  void aReductionOfTheGovernmentHasItsOwnAccount() {
    assertThat(
            amounts(
                booked(answer(paid(FIRST, 14_700, adjustment("CO", "ZZ253", 300))), claim(FIRST))))
        .containsExactly("1020 14700", "4110 300", "1100 -15000");
  }

  @Test
  void aFullDenialMovesNothing() {
    Booked booked = booked(answer(paid(FIRST, 0, adjustment("CO", "ZZ010", 15_000))), claim(FIRST));

    assertThat(booked.lines()).isEmpty();
    assertThat(booked.decisions().getFirst().deniedCents()).isEqualTo(15_000);
    assertThat(booked.decisions().getFirst().deniedCodes()).containsExactly("CO ZZ010");
  }

  @Test
  void aDeniedPartStaysOpen() {
    assertThat(
            amounts(
                booked(
                    answer(paid(FIRST, 10_000, adjustment("CO", "ZZ010", 5_000))), claim(FIRST))))
        .containsExactly("1020 10000", "1100 -10000");
  }

  @Test
  void anAdjustmentOfNothingNeedsNoRole() {
    assertThat(
            amounts(
                booked(answer(paid(FIRST, 15_000, adjustment("OA", "ZZ999", 0))), claim(FIRST))))
        .containsExactly("1020 15000", "1100 -15000");
  }

  @Test
  void thePaymentAboveTheChargeOfAContractIsTaken() {
    assertThat(
            amounts(
                booked(
                    answer(paid(FIRST, 16_000, adjustment("CO", "ZZ001", -1_000))), claim(FIRST))))
        .containsExactly("1020 16000", "4100 -1000", "1100 -15000");
  }

  @Test
  void aReversalIsParkedBeforeAnythingElse() {
    assertThat(reason(answer("22", true, -8_000, List.of(), paid(FIRST, -8_000)), null))
        .isEqualTo(Reason.REVERSAL);
  }

  @Test
  void aClaimThatNobodyKnowsIsParked() {
    assertThat(reason(gv01(), null)).isEqualTo(Reason.CLAIM_NOT_FOUND);
  }

  @Test
  void aLineThatNobodyKnowsIsParked() {
    assertThat(reason(gv01(), claim(SECOND))).isEqualTo(Reason.LINE_NOT_FOUND);
  }

  @Test
  void aClaimThatACheckHeldIsParked() {
    assertThat(reason(answer("1", true, 7_500, List.of(), gv01().lines().getFirst()), claim(FIRST)))
        .isEqualTo(Reason.HELD_BY_CHECK);
  }

  @Test
  void anotherChargeThanOursIsParked() {
    OurLine changed =
        new OurLine(
            FIRST.id(), FIRST.chargeLine(), 1, "ZZ101", List.of(), 14_000, 14_000, SERVED, false);
    assertThat(reason(gv01(), claim(changed))).isEqualTo(Reason.CHARGE_DIFFERS);
  }

  @Test
  void aCodeWithoutARoleIsParkedAndNamed() {
    Parked parked =
        (Parked)
            decide(answer(paid(FIRST, 14_000, adjustment("CO", "ZZ999", 1_000))), claim(FIRST));
    assertThat(parked.reason()).isEqualTo(Reason.UNMAPPED_CODE);
    assertThat(parked.codes()).containsExactly("CO ZZ999");
  }

  @Test
  void aCodeOfTheWholeClaimWithoutARoleIsParkedToo() {
    assertThat(
            reason(
                answer(List.of(adjustment("CO", "ZZ999", 1_000)), paid(FIRST, 15_000)),
                claim(FIRST)))
        .isEqualTo(Reason.UNMAPPED_CODE);
  }

  @Test
  void whatAnotherPayerPaidWaits() {
    assertThat(
            reason(
                answer(
                    paid(
                        FIRST,
                        1_000,
                        adjustment("OA", "ZZ020", 13_000),
                        adjustment("CO", "ZZ001", 1_000))),
                claim(FIRST)))
        .isEqualTo(Reason.PRIOR_PAYER);
  }

  @Test
  void aSecondDecisionIsParkedAndNotAnOverpayment() {
    OurLine decided =
        new OurLine(FIRST.id(), FIRST.chargeLine(), 1, "ZZ101", List.of(), 15_000, 0, SERVED, true);
    assertThat(reason(gv01(), claim(decided))).isEqualTo(Reason.ALREADY_DECIDED);
  }

  @ParameterizedTest
  @CsvSource({"14999, WOULD_OVERPAY", "15000,", "0, WOULD_OVERPAY"})
  void theOpenAmountDoesNotPassZero(long open, Reason expected) {
    OurLine line =
        new OurLine(
            FIRST.id(), FIRST.chargeLine(), 1, "ZZ101", List.of(), 15_000, open, SERVED, false);
    assertThat(reason(gv01(), claim(line))).isEqualTo(expected);
  }

  @Test
  void anAmountBelowZeroThatIsNoReversalIsHeld() {
    assertThat(
            reason(
                answer(
                    paid(
                        FIRST,
                        16_000,
                        adjustment("CO", "ZZ001", 1_000),
                        adjustment("PR", "ZZ003", -2_000))),
                claim(FIRST)))
        .isEqualTo(Reason.HELD_BY_CHECK);
    assertThat(
            reason(
                answer(paid(FIRST, -1_000, adjustment("CO", "ZZ001", 16_000)), paid(SECOND, 9_000)),
                claim(FIRST, SECOND)))
        .isEqualTo(Reason.HELD_BY_CHECK);
  }

  @Test
  void aDeniedPartAboveTheChargeIsHeld() {
    assertThat(
            reason(
                answer(
                    paid(
                        FIRST,
                        0,
                        adjustment("CO", "ZZ001", -5_000),
                        adjustment("CO", "ZZ010", 20_000))),
                claim(FIRST)))
        .isEqualTo(Reason.HELD_BY_CHECK);
  }

  @Test
  void whatDoesNotAddUpIsHeldEvenWhenNoCheckSaidSo() {
    assertThat(
            reason(answer("1", false, 7_999, List.of(), gv01().lines().getFirst()), claim(FIRST)))
        .isEqualTo(Reason.HELD_BY_CHECK);
    assertThat(reason(answer(paid(FIRST, 8_000, adjustment("CO", "ZZ001", 5_000))), claim(FIRST)))
        .isEqualTo(Reason.HELD_BY_CHECK);
  }

  @Test
  void theFirstReasonThatIsTrueWins() {
    PaidClaim bad =
        answer(
            "1",
            true,
            1,
            List.<Adjustment>of(),
            paid(FIRST, 1, adjustment("CO", "ZZ999", 5), adjustment("OA", "ZZ020", 5)));
    assertThat(reason(bad, claim(SECOND))).isEqualTo(Reason.LINE_NOT_FOUND);
    assertThat(reason(bad, claim(FIRST))).isEqualTo(Reason.HELD_BY_CHECK);
  }

  private static Booked booked(PaidClaim paid, OurClaim ours) {
    return (Booked) decide(paid, ours);
  }

  private static Reason reason(PaidClaim paid, OurClaim ours) {
    return decide(paid, ours) instanceof Parked parked ? parked.reason() : null;
  }

  private static Outcome decide(PaidClaim paid, OurClaim ours) {
    return PostingPolicy.decide(paid, ours, ROLES, Account.ERA_CLEARING, REMITTANCE);
  }

  private static List<String> amounts(Booked booked) {
    return booked.lines().stream().map(line -> line.account().code() + " " + line.cents()).toList();
  }
}
