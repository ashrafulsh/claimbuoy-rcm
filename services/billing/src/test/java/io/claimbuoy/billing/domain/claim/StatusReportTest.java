package io.claimbuoy.billing.domain.claim;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.claim.StatusInquiry.State;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StatusReportTest {

  private static final Map<String, CategoryRole> ROLES =
      Map.of(
          "ZZA1", CategoryRole.ACCEPTED,
          "ZZA3", CategoryRole.REJECTED,
          "ZZP1", CategoryRole.PENDING,
          "ZZF1", CategoryRole.FINALIZED);

  @ParameterizedTest
  @CsvSource({
    "ZZF1,FINALIZED",
    "ZZP1,IN_PROCESS",
    "ZZA1,IN_PROCESS",
    "ZZA3,NOT_FOUND",
    "ZZX9,UNCLEAR",
    "'',UNCLEAR",
    "ZZA3 ZZP1,IN_PROCESS",
    "ZZP1 ZZF1,FINALIZED",
    "ZZX9 ZZF1,FINALIZED"
  })
  void theBestKnownGroupDecides(String categories, State state) {
    assertThat(State.of(List.of(categories.split(" ")), ROLES)).isEqualTo(state);
  }
}
