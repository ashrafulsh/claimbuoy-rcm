package io.claimbuoy.ledger.domain.posting;

import static io.claimbuoy.ledger.domain.posting.Remits.FIRST;
import static io.claimbuoy.ledger.domain.posting.Remits.adjustment;
import static io.claimbuoy.ledger.domain.posting.Remits.answer;
import static io.claimbuoy.ledger.domain.posting.Remits.gv01;
import static io.claimbuoy.ledger.domain.posting.Remits.paid;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Booked;
import io.claimbuoy.ledger.domain.posting.Reversal.Match;
import io.claimbuoy.ledger.domain.posting.Reversal.Original;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReversalTest {

  private static final UUID FILE = UUID.randomUUID();
  private static final UUID LATER = UUID.randomUUID();

  private static List<JournalLine> booked(PaidClaim paid, Account cash) {
    return ((Booked) PostingPolicy.decide(paid, Remits.claim(FIRST), Remits.ROLES, cash, FILE))
        .lines();
  }

  private static List<String> texts(List<JournalLine> lines) {
    return lines.stream().map(line -> line.account().code() + " " + line.cents()).sorted().toList();
  }

  private static PaidClaim back(long paid, Adjustment... adjustments) {
    return answer(
        "22",
        false,
        paid,
        List.of(),
        new PaidLine(
            FIRST.no(),
            FIRST.reference(),
            FIRST.code(),
            FIRST.modifiers(),
            -15_000,
            paid,
            List.of(adjustments)));
  }

  private static final Adjustment CONTRACT = adjustment("CO", "ZZ001", -5_000);

  @Test
  void theReversalAndTheCorrectionOfGv05() {
    List<JournalLine> reversal =
        Reversal.mirror(booked(gv01(), Account.ERA_CLEARING), Account.ERA_CLEARING, LATER);

    assertThat(texts(reversal))
        .containsExactly("1020 -8000", "1100 15000", "1200 -2000", "4100 -5000");
    assertThat(reversal)
        .allSatisfy(
            line -> {
              assertThat(line.about().remittance()).isEqualTo(LATER);
              assertThat(line.about().chargeLine()).isEqualTo(FIRST.chargeLine());
            });
    assertThat(
            texts(
                booked(
                    answer(
                        paid(
                            FIRST,
                            6_000,
                            adjustment("CO", "ZZ001", 5_000),
                            adjustment("PR", "ZZ003", 4_000))),
                    Account.ERA_CLEARING)))
        .containsExactly("1020 6000", "1100 -15000", "1200 4000", "4100 5000");
  }

  @Test
  void aClaimThatWasParkedAndSolvedIsTakenBackWhole() {
    List<JournalLine> all = new ArrayList<>();
    var nobody =
        new io.claimbuoy.ledger.domain.Dimensions(null, null, null, Remits.PAYER, null, FILE, null);
    all.add(new JournalLine(Account.ERA_CLEARING, 8_000, nobody));
    all.add(new JournalLine(Account.UNAPPLIED_INSURANCE, -8_000, nobody));
    all.addAll(booked(gv01(), Account.UNAPPLIED_INSURANCE));

    assertThat(texts(Reversal.mirror(all, Account.ERA_CLEARING, LATER)))
        .containsExactly("1020 -8000", "1100 15000", "1200 -2000", "4100 -5000");
    assertThat(texts(Reversal.mirror(all, Account.UNAPPLIED_INSURANCE, LATER)))
        .containsExactly("1100 15000", "1200 -2000", "2100 -8000", "4100 -5000");
  }

  @Test
  void mirrorUsesOurRoles() {
    List<JournalLine> before =
        ((Booked)
                PostingPolicy.decide(
                    gv01(),
                    Remits.claim(FIRST),
                    (payer, group, reason) ->
                        reason.equals("ZZ001") ? Role.SEQUESTRATION : Role.PATIENT_COINSURANCE,
                    Account.ERA_CLEARING,
                    FILE))
            .lines();

    assertThat(texts(Reversal.mirror(before, Account.ERA_CLEARING, LATER)))
        .containsExactly("1020 -8000", "1100 15000", "1200 -2000", "4110 -5000");
  }

  @Test
  void theSameFiguresAreTheSame() {
    assertThat(Reversal.compare(back(-8_000, adjustment("PR", "ZZ003", -2_000), CONTRACT), gv01()))
        .isEqualTo(Match.SAME);
  }

  @Test
  void omittedPatientPart() {
    assertThat(Reversal.compare(back(-8_000, CONTRACT), gv01()))
        .isEqualTo(Match.WITHOUT_PATIENT_PART);
  }

  @Test
  void otherDifferenceParks() {
    assertThat(Reversal.compare(back(-8_000, CONTRACT, adjustment("PR", "ZZ003", -1)), gv01()))
        .isEqualTo(Match.OTHER);
    assertThat(
            Reversal.compare(
                back(-8_000, adjustment("PR", "ZZ003", -2_000), adjustment("CO", "ZZ002", -5_000)),
                gv01()))
        .isEqualTo(Match.OTHER);
    assertThat(Reversal.compare(back(-8_000), gv01())).isEqualTo(Match.OTHER);
    assertThat(Reversal.compare(answer("22", false, -8_000, List.of(CONTRACT)), gv01()))
        .isEqualTo(Match.OTHER);
  }

  private static Original original(
      String name, boolean parked, boolean before, boolean sameFile, boolean sameNumber) {
    return new Original(
        UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
        parked,
        before,
        sameFile,
        sameNumber);
  }

  private static final Original POSTED = original("posted", false, true, false, true);
  private static final Original OLDER = original("older", false, true, false, true);
  private static final Original PARKED = original("parked", true, true, false, true);

  @Test
  void parkedMoneyGoesFirst() {
    assertThat(Reversal.pick(List.of(POSTED, PARKED), false)).contains(PARKED);
    assertThat(Reversal.pick(List.of(POSTED, OLDER), false)).contains(POSTED);
  }

  @Test
  void theDecisionThatIsReplacedGoesFirst() {
    Original here = original("here", false, true, true, true);

    assertThat(Reversal.pick(List.of(PARKED, POSTED), true)).contains(POSTED);
    assertThat(Reversal.pick(List.of(here, POSTED), true)).contains(POSTED);
    assertThat(Reversal.pick(List.of(PARKED), true)).contains(PARKED);
    assertThat(Reversal.pick(List.of(here), true)).contains(here);
  }

  @Test
  void nothingThatFollowsIsTakenBack() {
    assertThat(Reversal.pick(List.of(original("later", false, false, false, true)), false))
        .isEmpty();
  }

  @Test
  void theNumberOfThePayerCountsMore() {
    Original other = original("other", true, true, false, false);

    assertThat(Reversal.pick(List.of(other, POSTED), false)).contains(POSTED);
    assertThat(Reversal.pick(List.of(other), false)).contains(other);
  }
}
