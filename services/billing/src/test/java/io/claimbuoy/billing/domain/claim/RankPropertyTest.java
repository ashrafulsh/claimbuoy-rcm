package io.claimbuoy.billing.domain.claim;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RankPropertyTest {

  private static final List<SubmissionState> ANSWERS =
      Arrays.stream(SubmissionState.values()).filter(SubmissionState::isOut).toList();

  @ParameterizedTest
  @CsvSource({
    "READY, false",
    "ADJUDICATED_PAID, false",
    "ADJUDICATED_DENIED, false",
    "READY, true"
  })
  void anyOrderOfTheSameAnswersEndsTheSame(ClaimState before, boolean isFollowedByAnother) {
    Random chance = new Random(20261226);
    for (int run = 0; run < 5_000; run++) {
      List<SubmissionState> answers = new ArrayList<>();
      for (int more = chance.nextInt(6); more >= 0; more--) {
        answers.add(ANSWERS.get(chance.nextInt(ANSWERS.size())));
      }
      Standing first = settled(answers, before, isFollowedByAnother);
      Collections.shuffle(answers, chance);
      answers.add(answers.get(chance.nextInt(answers.size())));

      assertThat(settled(answers, before, isFollowedByAnother)).as("%s", answers).isEqualTo(first);
      assertThat(first.submission()).isEqualTo(Collections.max(answers));
    }
  }

  private static Standing settled(
      List<SubmissionState> answers, ClaimState before, boolean isFollowedByAnother) {
    Standing standing =
        new Standing(
            SubmissionState.QUEUED,
            ClaimState.QUEUED,
            before,
            false,
            !isFollowedByAnother,
            isFollowedByAnother);
    for (SubmissionState answer : answers) {
      standing = standing.after(answer);
    }
    return standing;
  }
}
