package io.claimbuoy.billing.domain.claim;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.claim.Standing.Doubt;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StandingTest {

  private static final Map<String, CategoryRole> ROLES =
      Map.of(
          "ZZA2", CategoryRole.ACCEPTED,
          "ZZA3", CategoryRole.REJECTED,
          "ZZP1", CategoryRole.PENDING,
          "ZZF1", CategoryRole.FINALIZED);

  @ParameterizedTest
  @CsvSource({
    "SUBMITTED, SUBMITTED, READY, ACCEPTED, ACCEPTED_BY_CLEARINGHOUSE, false",
    "SUBMITTED, SUBMITTED, READY, ACCEPTED_BY_PAYER, ACCEPTED_BY_PAYER, false",
    "SUBMITTED, SUBMITTED, READY, REJECTED, REJECTED, true",
    "ACCEPTED, ACCEPTED_BY_CLEARINGHOUSE, READY, REJECTED, REJECTED, true",
    "SUBMITTED, SUBMITTED, ADJUDICATED_PAID, REJECTED, ADJUDICATED_PAID, true",
    "SUBMITTED, ADJUDICATED_PAID, READY, REJECTED, ADJUDICATED_PAID, false",
    "SUBMITTED, ADJUDICATED_PAID, READY, ACCEPTED_BY_PAYER, ADJUDICATED_PAID, false",
    "SUBMITTED, VOIDED, READY, ACCEPTED_BY_PAYER, VOIDED, false",
    "ACCEPTED_BY_PAYER, ACCEPTED_BY_PAYER, READY, REJECTED, ACCEPTED_BY_PAYER, false",
    "OMITTED, SCRUB_FAILED, READY, ACCEPTED_BY_PAYER, SCRUB_FAILED, false",
  })
  void theClaimFollowsItsLastTry(
      SubmissionState sent,
      ClaimState claim,
      ClaimState before,
      SubmissionState answer,
      ClaimState wanted,
      boolean isRejected) {
    Standing after = new Standing(sent, claim, before, false, true, false).after(answer);

    assertThat(after.claim()).isEqualTo(wanted);
    assertThat(after.isRejected()).isEqualTo(isRejected);
  }

  @ParameterizedTest
  @CsvSource({
    "READY, READY, ACCEPTED_BY_PAYER",
    "SCRUB_FAILED, READY, ACCEPTED_BY_PAYER",
    "REJECTED, READY, ACCEPTED_BY_PAYER",
    "ADJUDICATED_PAID, ADJUDICATED_PAID, ACCEPTED_BY_PAYER",
    "ADJUDICATED_PAID, READY, ADJUDICATED_PAID",
    "VOIDED, READY, VOIDED",
  })
  void aPayerMayTakeWhatWasRejectedBefore(ClaimState claim, ClaimState before, ClaimState wanted) {
    Standing rejected = new Standing(SubmissionState.REJECTED, claim, before, true, true, false);

    assertThat(rejected.after(SubmissionState.ACCEPTED_BY_PAYER).claim()).isEqualTo(wanted);
  }

  @Test
  void anOldTryMovesNothingWhileALaterOneIsOut() {
    Standing old =
        new Standing(
            SubmissionState.REJECTED, ClaimState.SUBMITTED, ClaimState.READY, false, false, true);

    Standing after = old.after(SubmissionState.ACCEPTED_BY_PAYER);

    assertThat(after.submission()).isEqualTo(SubmissionState.ACCEPTED_BY_PAYER);
    assertThat(after.claim()).isEqualTo(ClaimState.SUBMITTED);
  }

  @ParameterizedTest
  @CsvSource({
    "ABANDONED, ACCEPTED, false, ARRIVED_LATE",
    "ABANDONED, ACCEPTED_BY_PAYER, false, ARRIVED_LATE",
    "ABANDONED, REJECTED, false, NONE",
    "ACCEPTED_BY_PAYER, REJECTED, false, ANSWER_CONFLICT",
    "ACCEPTED_BY_PAYER, ACCEPTED, false, NONE",
    "REJECTED, ACCEPTED_BY_PAYER, true, TWO_LIVE_CLAIMS",
    "REJECTED, ACCEPTED_BY_PAYER, false, NONE",
    "REJECTED, ACCEPTED, true, NONE",
    "SUBMITTED, REJECTED, false, NONE",
  })
  void aContradictionNeedsAPerson(
      SubmissionState sent, SubmissionState answer, boolean hasLaterOut, Doubt doubt) {
    Standing standing =
        new Standing(
            sent, ClaimState.SUBMITTED, ClaimState.READY, false, !hasLaterOut, hasLaterOut);

    assertThat(standing.doubtAbout(answer)).isEqualTo(doubt);
  }

  @ParameterizedTest
  @CsvSource({
    "ZZA2, false, ACCEPTED, false, ''",
    "ZZA2, true, ACCEPTED_BY_PAYER, false, ''",
    "ZZA3, true, REJECTED, false, ''",
    "ZZA2 ZZA3, true, REJECTED, true, ''",
    "ZZP1, true, SUBMITTED, false, ''",
    "ZZF1, false, SUBMITTED, false, ''",
    "ZZX9, true, QUEUED, false, ZZX9",
    "ZZX9 ZZA2 ZZX9, false, ACCEPTED, false, ZZX9",
  })
  void theCategoryDecidesWhatAnAnswerSays(
      String categories, boolean hasNumber, SubmissionState says, boolean contradicts, String un) {
    Acknowledgement heard =
        Acknowledgement.of(Arrays.asList(categories.split(" ")), ROLES, hasNumber);

    assertThat(heard)
        .isEqualTo(new Acknowledgement(says, contradicts, un.isEmpty() ? List.of() : List.of(un)));
  }

  @ParameterizedTest
  @CsvSource({
    "2026-12-24, 2026-12-24",
    "2026-12-20, 2026-12-20",
    "2026-12-19, 2026-12-26",
    "2026-12-27, 2026-12-26",
    "2025-12-24, 2026-12-26",
    ", 2026-12-26",
  })
  void aDayThatCannotBeIsTheDayOfTheAnswer(LocalDate said, LocalDate met) {
    assertThat(Deadline.metOn(said, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 26)))
        .isEqualTo(met);
  }
}
