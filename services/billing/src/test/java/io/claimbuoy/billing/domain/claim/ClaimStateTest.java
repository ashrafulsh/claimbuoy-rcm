package io.claimbuoy.billing.domain.claim;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class ClaimStateTest {

  private static final String DECIDED = "ADJUDICATED_PAID ADJUDICATED_PARTIAL ADJUDICATED_DENIED ";

  private static final Map<String, String> CLAIM =
      Map.ofEntries(
          Map.entry("DRAFT", "SCRUB_FAILED READY VOIDED"),
          Map.entry("SCRUB_FAILED", "READY ACCEPTED_BY_PAYER VOIDED"),
          Map.entry("READY", "SCRUB_FAILED QUEUED ACCEPTED_BY_PAYER VOIDED"),
          Map.entry(
              "QUEUED",
              "DRAFT SCRUB_FAILED READY SUBMITTED ACCEPTED_BY_CLEARINGHOUSE ACCEPTED_BY_PAYER"
                  + " REJECTED VOIDED CLOSED "
                  + DECIDED),
          Map.entry(
              "SUBMITTED",
              "QUEUED ACCEPTED_BY_CLEARINGHOUSE ACCEPTED_BY_PAYER REJECTED VOIDED CLOSED "
                  + DECIDED),
          Map.entry(
              "ACCEPTED_BY_CLEARINGHOUSE", "ACCEPTED_BY_PAYER REJECTED VOIDED CLOSED " + DECIDED),
          Map.entry("ACCEPTED_BY_PAYER", "REJECTED VOIDED CLOSED " + DECIDED),
          Map.entry("REJECTED", "SCRUB_FAILED READY ACCEPTED_BY_PAYER VOIDED " + DECIDED),
          Map.entry("ADJUDICATED_PAID", "QUEUED ACCEPTED_BY_PAYER CLOSED VOIDED " + DECIDED),
          Map.entry("ADJUDICATED_PARTIAL", "QUEUED ACCEPTED_BY_PAYER CLOSED VOIDED " + DECIDED),
          Map.entry("ADJUDICATED_DENIED", "QUEUED ACCEPTED_BY_PAYER CLOSED VOIDED " + DECIDED),
          Map.entry("CLOSED", "QUEUED ACCEPTED_BY_PAYER VOIDED " + DECIDED),
          Map.entry("VOIDED", ""));

  private static final Map<String, String> SUBMISSION =
      Map.of(
          "QUEUED", "SUBMITTED OMITTED ABANDONED ACCEPTED REJECTED ACCEPTED_BY_PAYER",
          "SUBMITTED", "ACCEPTED REJECTED ACCEPTED_BY_PAYER",
          "OMITTED", "",
          "ABANDONED", "",
          "ACCEPTED", "REJECTED ACCEPTED_BY_PAYER",
          "REJECTED", "ACCEPTED_BY_PAYER",
          "ACCEPTED_BY_PAYER", "");

  static Stream<Arguments> claims() {
    return Arrays.stream(ClaimState.values())
        .flatMap(from -> Arrays.stream(ClaimState.values()).map(to -> Arguments.of(from, to)));
  }

  @ParameterizedTest
  @MethodSource("claims")
  void aClaimMovesOnlyAlongTheList(ClaimState from, ClaimState to) {
    boolean listed = from != to && listed(CLAIM, from).contains(to.name());
    assertThat(from.canBecome(to)).isEqualTo(listed);
    assertThat(to.before().contains(from)).isEqualTo(listed);
  }

  static Stream<Arguments> submissions() {
    return Arrays.stream(SubmissionState.values())
        .flatMap(from -> Arrays.stream(SubmissionState.values()).map(to -> Arguments.of(from, to)));
  }

  @ParameterizedTest
  @MethodSource("submissions")
  void aSubmissionMovesOnlyAlongTheList(SubmissionState from, SubmissionState to) {
    assertThat(from.canBecome(to)).isEqualTo(listed(SUBMISSION, from).contains(to.name()));
  }

  @ParameterizedTest
  @MethodSource("claims")
  void aFailedTryGoesBackToTheDecisionThatStands(ClaimState before, ClaimState wanted) {
    boolean decided =
        Stream.of("ADJUDICATED_PAID", "ADJUDICATED_PARTIAL", "ADJUDICATED_DENIED", "CLOSED")
            .anyMatch(before.name()::equals);
    assertThat(before.afterFailedTry(wanted)).isEqualTo(decided ? before : wanted);
  }

  private static java.util.Set<String> listed(Map<String, String> all, Enum<?> from) {
    return Arrays.stream(all.get(from.name()).split(" ")).collect(Collectors.toSet());
  }

  @ParameterizedTest
  @EnumSource(ClaimState.class)
  void aClaimIsOutFromTheQueueToItsEnd(ClaimState state) {
    assertThat(state.isOut())
        .isEqualTo(
            !Set.of("DRAFT", "SCRUB_FAILED", "READY", "REJECTED", "VOIDED").contains(state.name()));
  }
}
