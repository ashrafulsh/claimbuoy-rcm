package io.claimbuoy.billing.domain.claim;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.PayerRule.CorrectedClaimPolicy;
import io.claimbuoy.billing.domain.claim.FrequencyPolicy.Answer;
import io.claimbuoy.billing.domain.claim.FrequencyPolicy.Last;
import io.claimbuoy.billing.domain.claim.FrequencyPolicy.Wanted;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FrequencyPolicyTest {

  @ParameterizedTest
  @CsvSource({
    "NONE,    FREQ_7_8,       SEND,    false, false, NEW",
    "NONE,    NEW_CLAIM_ONLY, SEND,    false, false, NEW",
    "FAILED,  FREQ_7_8,       SEND,    false, false, NEW",
    "FAILED,  NEW_CLAIM_ONLY, SEND,    false, false, NEW",
    "FAILED,  FREQ_7_8,       SEND,    true,  false, NEW",
    "DECIDED, FREQ_7_8,       CORRECT, true,  false, REPLACE",
    "DECIDED, FREQ_7_8,       CORRECT, true,  true,  REPLACE",
    "DECIDED, FREQ_7_8,       VOID,    true,  false, VOID",
    "DECIDED, NEW_CLAIM_ONLY, CORRECT, true,  false, APPEAL_INSTEAD",
    "DECIDED, NEW_CLAIM_ONLY, CORRECT, false, false, APPEAL_INSTEAD",
    "DECIDED, NEW_CLAIM_ONLY, CORRECT, true,  true,  NEW",
    "DECIDED, NEW_CLAIM_ONLY, VOID,    true,  false, VOID_NOT_ACCEPTED",
    "DECIDED, NEW_CLAIM_ONLY, VOID,    false, true,  VOID_NOT_ACCEPTED",
    "DECIDED, FREQ_7_8,       CORRECT, false, false, PAYER_NUMBER_MISSING",
    "DECIDED, FREQ_7_8,       VOID,    false, false, PAYER_NUMBER_MISSING",
    "OPEN,    FREQ_7_8,       SEND,    true,  true,  ANSWER_OPEN",
    "OPEN,    FREQ_7_8,       CORRECT, true,  true,  ANSWER_OPEN",
    "OPEN,    NEW_CLAIM_ONLY, VOID,    false, false, ANSWER_OPEN",
    "NONE,    FREQ_7_8,       CORRECT, false, false, NOT_DECIDED",
    "NONE,    NEW_CLAIM_ONLY, VOID,    false, false, NOT_DECIDED",
    "VOIDED,  FREQ_7_8,       CORRECT, true,  false, VOIDED_ALREADY",
    "VOIDED,  NEW_CLAIM_ONLY, SEND,    false, true,  VOIDED_ALREADY",
    "FAILED,  FREQ_7_8,       VOID,    true,  false, NOT_DECIDED",
    "DECIDED, FREQ_7_8,       SEND,    true,  false, DECIDED_ALREADY",
    "DECIDED, NEW_CLAIM_ONLY, SEND,    false, true,  DECIDED_ALREADY",
  })
  void eachRowOfTheRule(
      Last last,
      CorrectedClaimPolicy policy,
      Wanted wanted,
      boolean hasPayerNumber,
      boolean asked,
      Answer expected) {
    assertThat(FrequencyPolicy.of(last, policy, wanted, hasPayerNumber, asked)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource({"NEW, 1", "REPLACE, 7", "VOID, 8", "APPEAL_INSTEAD,", "ANSWER_OPEN,"})
  void onlyThreeAnswersLetAClaimGo(Answer answer, String code) {
    assertThat(answer.code()).isEqualTo(code);
  }

  @ParameterizedTest
  @CsvSource({
    "DRAFT, NONE",
    "SCRUB_FAILED, NONE",
    "READY, NONE",
    "VOIDED, VOIDED",
    "REJECTED, FAILED",
    "QUEUED, OPEN",
    "SUBMITTED, OPEN",
    "ACCEPTED_BY_CLEARINGHOUSE, OPEN",
    "ACCEPTED_BY_PAYER, OPEN",
    "ADJUDICATED_PAID, DECIDED",
    "ADJUDICATED_PARTIAL, DECIDED",
    "ADJUDICATED_DENIED, DECIDED",
    "CLOSED, DECIDED",
  })
  void theStateOfTheClaimTellsWhatHappenedLast(ClaimState state, Last expected) {
    assertThat(Last.of(state)).isEqualTo(expected);
  }
}
