package io.claimbuoy.ledger.domain.posting;

import static io.claimbuoy.ledger.domain.posting.Remits.FIRST;
import static io.claimbuoy.ledger.domain.posting.Remits.ROLES;
import static io.claimbuoy.ledger.domain.posting.Remits.SECOND;
import static io.claimbuoy.ledger.domain.posting.Remits.adjustment;
import static io.claimbuoy.ledger.domain.posting.Remits.answer;
import static io.claimbuoy.ledger.domain.posting.Remits.claim;
import static io.claimbuoy.ledger.domain.posting.Remits.paid;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.domain.posting.ByHand.Checked;
import io.claimbuoy.ledger.domain.posting.ByHand.Fault;
import io.claimbuoy.ledger.domain.posting.ByHand.Refused;
import io.claimbuoy.ledger.domain.posting.ByHand.SecondPersonNeeded;
import io.claimbuoy.ledger.domain.posting.ByHand.Taken;
import io.claimbuoy.ledger.domain.posting.ByHand.Typed;
import io.claimbuoy.ledger.domain.posting.ByHand.Wrong;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PostByHandTest {

  private static final UUID REMITTANCE = UUID.randomUUID();
  private static final PaidClaim GV_18 =
      answer(
          paid(FIRST, 7_500, adjustment("CO", "ZZ001", 5_000), adjustment("PR", "ZZ003", 2_000)));

  private static Typed typed(OurLine line, long paid, long contract, long patient) {
    return new Typed(line.id(), paid, contract, 0, patient);
  }

  private static Checked check(PaidClaim paid, OurClaim ours, Typed... typed) {
    return ByHand.check(paid, ours, ROLES, List.of(typed), REMITTANCE);
  }

  private static OurLine with(OurLine line, long open, boolean decided) {
    return new OurLine(
        line.id(),
        line.chargeLine(),
        line.no(),
        line.code(),
        line.modifiers(),
        line.chargeCents(),
        open,
        line.serviceDate(),
        decided);
  }

  private static List<String> entry(Checked checked) {
    assertThat(checked).isInstanceOf(Taken.class);
    return ((Taken) checked)
        .booked().lines().stream().map(line -> line.account().code() + " " + line.cents()).toList();
  }

  private static List<Fault> faults(Checked checked) {
    assertThat(checked).isInstanceOf(Refused.class);
    return ((Refused) checked).faults();
  }

  @Test
  void theFiguresOfTheFileNeedOnePerson() {
    assertThat(entry(check(GV_18, claim(FIRST), typed(FIRST, 7_500, 5_000, 2_000))))
        .containsExactly("2100 7500", "4100 5000", "1200 2000", "1100 -14500");
  }

  @Test
  void lessThanTheFileOnlyLeavesMoreOpen() {
    assertThat(entry(check(GV_18, claim(FIRST), typed(FIRST, 7_500, 0, 0))))
        .containsExactly("2100 7500", "1100 -7500");
  }

  @Test
  void moreThanTheFileNeedsASecondPerson() {
    assertThat(check(GV_18, claim(FIRST), typed(FIRST, 7_500, 5_500, 2_000)))
        .isInstanceOf(SecondPersonNeeded.class);
    assertThat(check(GV_18, claim(FIRST), typed(FIRST, 7_500, 5_000, 2_001)))
        .isInstanceOf(SecondPersonNeeded.class);
    assertThat(check(GV_18, claim(FIRST), new Typed(FIRST.id(), 7_500, 0, 1, 0)))
        .isInstanceOf(SecondPersonNeeded.class);
  }

  @Test
  void movingAPartToAnotherLineNeedsASecondPerson() {
    PaidClaim both =
        answer(
            paid(FIRST, 7_500, adjustment("CO", "ZZ001", 5_000)),
            paid(SECOND, 6_000, adjustment("CO", "ZZ001", 3_000)));

    assertThat(
            check(
                both,
                claim(FIRST, SECOND),
                typed(FIRST, 7_500, 5_100, 0),
                typed(SECOND, 6_000, 2_900, 0)))
        .isInstanceOf(SecondPersonNeeded.class);
  }

  @Test
  void nothingPaidAndSomethingGivenUpNeedsASecondPerson() {
    OurLine decided = with(FIRST, 15_000, true);
    PaidClaim again = answer(paid(decided, 0, adjustment("CO", "ZZ001", 15_000)));

    assertThat(check(again, claim(decided), typed(decided, 0, 15_000, 0)))
        .isInstanceOf(SecondPersonNeeded.class);
  }

  @Test
  void aLineTheFileDoesNotNameIsMeasuredAgainstTheWholeClaim() {
    OurLine stranger = Remits.ours(7, "ZZ777", 15_000);
    PaidClaim unknown = answer(paid(stranger, 7_500, adjustment("CO", "ZZ001", 5_000)));

    assertThat(entry(check(unknown, claim(FIRST), typed(FIRST, 7_500, 5_000, 0))))
        .containsExactly("2100 7500", "4100 5000", "1100 -12500");
    assertThat(check(unknown, claim(FIRST), typed(FIRST, 7_500, 5_001, 0)))
        .isInstanceOf(SecondPersonNeeded.class);
  }

  @Test
  void thePaidPartsAddUpToThePayment() {
    assertThat(faults(check(GV_18, claim(FIRST), typed(FIRST, 7_499, 5_000, 2_000))))
        .containsExactly(new Fault(0, "paidCents", Wrong.PAID_DIFFERS));
    assertThat(faults(check(GV_18, claim(FIRST), typed(FIRST, 7_501, 5_000, 2_000))))
        .containsExactly(new Fault(0, "paidCents", Wrong.PAID_DIFFERS));
  }

  @Test
  void allPartsHaveTheSignOfThePayment() {
    assertThat(faults(check(GV_18, claim(FIRST), typed(FIRST, 7_500, -1, 0))))
        .containsExactly(new Fault(0, "contractCents", Wrong.OTHER_SIGN));
    assertThat(
            faults(
                check(
                    GV_18,
                    claim(FIRST, SECOND),
                    typed(FIRST, 7_600, 0, 0),
                    typed(SECOND, -100, 0, 0))))
        .containsExactly(new Fault(1, "paidCents", Wrong.OTHER_SIGN));
  }

  @Test
  void aLineDoesNotFallBelowZero() {
    OurLine nearlyPaid = with(FIRST, 7_499, false);

    assertThat(faults(check(GV_18, claim(nearlyPaid), typed(nearlyPaid, 7_500, 0, 0))))
        .containsExactly(new Fault(0, "paidCents", Wrong.MORE_THAN_OPEN));
    OurLine exact = with(FIRST, 7_500, false);
    assertThat(entry(check(GV_18, claim(exact), typed(exact, 7_500, 0, 0))))
        .containsExactly("2100 7500", "1100 -7500");
  }

  @Test
  void onlyLinesOfTheClaimAndEachOnce() {
    assertThat(faults(check(GV_18, claim(FIRST), typed(SECOND, 7_500, 0, 0))))
        .containsExactly(new Fault(0, "claimLineId", Wrong.NO_SUCH_LINE));
    assertThat(
            faults(check(GV_18, claim(FIRST), typed(FIRST, 7_000, 0, 0), typed(FIRST, 500, 0, 0))))
        .containsExactly(new Fault(1, "claimLineId", Wrong.LINE_TWICE));
  }

  @Test
  void aLineThatIsNotTouchedIsNotDecided() {
    Taken taken =
        (Taken)
            check(
                GV_18,
                claim(FIRST, SECOND),
                typed(FIRST, 7_500, 5_000, 2_000),
                typed(SECOND, 0, 0, 0));

    assertThat(taken.booked().decisions()).extracting(one -> one.line().no()).containsExactly(1);
  }

  @Test
  void aDenialThatDoesNotAddUpIsTakenWithItsCodes() {
    PaidClaim denied = answer(paid(FIRST, 0, adjustment("CO", "ZZ010", 14_000)));

    Taken taken = (Taken) check(denied, claim(FIRST), typed(FIRST, 0, 0, 0));

    assertThat(taken.booked().lines()).isEmpty();
    assertThat(taken.booked().decisions())
        .singleElement()
        .satisfies(one -> assertThat(one.deniedCodes()).containsExactly("CO ZZ010"))
        .satisfies(one -> assertThat(one.deniedCents()).isEqualTo(14_000));
  }

  @Test
  void negativePayment() {
    OurLine paidBefore = with(FIRST, 0, true);
    PaidClaim back =
        answer(
            paid(
                paidBefore,
                -7_500,
                adjustment("CO", "ZZ001", -5_000),
                adjustment("PR", "ZZ003", -2_000)));

    assertThat(entry(check(back, claim(paidBefore), typed(paidBefore, -7_500, -5_000, -2_000))))
        .containsExactly("2100 -7500", "4100 -5000", "1200 -2000", "1100 14500");
    assertThat(check(back, claim(paidBefore), typed(paidBefore, -7_500, -4_000, -2_000)))
        .isInstanceOf(SecondPersonNeeded.class);
    assertThat(faults(check(back, claim(paidBefore), typed(paidBefore, -7_500, -5_000, 2_000))))
        .containsExactly(new Fault(0, "patientCents", Wrong.OTHER_SIGN));
    OurLine partlyOpen = with(FIRST, 501, true);
    assertThat(faults(check(back, claim(partlyOpen), typed(partlyOpen, -7_500, -5_000, -2_000))))
        .containsExactly(new Fault(0, "paidCents", Wrong.MORE_THAN_CHARGED));
  }

  @Test
  void figuresThatAreTooLargeToAddAreNoMeasure() {
    PaidClaim huge =
        answer(
            paid(
                FIRST,
                7_500,
                adjustment("CO", "ZZ001", Long.MAX_VALUE),
                adjustment("CO", "ZZ001", Long.MAX_VALUE)));

    assertThat(entry(check(huge, claim(FIRST), typed(FIRST, 7_500, 0, 0))))
        .containsExactly("2100 7500", "1100 -7500");
    assertThat(check(huge, claim(FIRST), typed(FIRST, 7_500, 1, 0)))
        .isInstanceOf(SecondPersonNeeded.class);
  }
}
