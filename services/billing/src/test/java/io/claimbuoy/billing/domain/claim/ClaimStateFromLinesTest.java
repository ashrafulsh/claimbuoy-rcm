package io.claimbuoy.billing.domain.claim;

import static io.claimbuoy.billing.domain.claim.PaidLines.Line.DENIED;
import static io.claimbuoy.billing.domain.claim.PaidLines.Line.OPEN;
import static io.claimbuoy.billing.domain.claim.PaidLines.Line.PAID;
import static io.claimbuoy.billing.domain.claim.PaidLines.Line.PARTLY_DENIED;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.claim.PaidLines.Line;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class ClaimStateFromLinesTest {

  static Stream<Arguments> claims() {
    return Stream.of(
        Arguments.of(List.of(PAID, PAID), ClaimState.ADJUDICATED_PAID),
        Arguments.of(List.of(DENIED, DENIED), ClaimState.ADJUDICATED_DENIED),
        Arguments.of(List.of(PAID, DENIED), ClaimState.ADJUDICATED_PARTIAL),
        Arguments.of(List.of(PAID, OPEN), ClaimState.ADJUDICATED_PARTIAL),
        Arguments.of(List.of(DENIED, OPEN), ClaimState.ADJUDICATED_PARTIAL),
        Arguments.of(List.of(PARTLY_DENIED), ClaimState.ADJUDICATED_PARTIAL));
  }

  @ParameterizedTest
  @MethodSource("claims")
  void theLinesDecideTheState(List<Line> lines, ClaimState state) {
    assertThat(PaidLines.stateOf(lines)).isEqualTo(state);
  }

  @ParameterizedTest
  @CsvSource({"10000, 0, PAID", "0, 0, PAID", "0, 15000, DENIED", "5000, 1, PARTLY_DENIED"})
  void aLineIsDeniedWhenNothingIsAllowed(long allowed, long denied, Line line) {
    assertThat(Line.of(allowed, denied)).isEqualTo(line);
  }

  @Test
  void aLineWithoutADecisionIsOpen() {
    assertThat(Line.of(null, null)).isEqualTo(OPEN);
  }
}
