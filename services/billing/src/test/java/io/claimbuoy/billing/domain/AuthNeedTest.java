package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.AuthNeed.Granted;
import io.claimbuoy.billing.domain.AuthNeed.Result;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AuthNeedTest {

  private static final List<String> MASKS = List.of("ZZ3*", "ZZ999");
  private static final UUID SCAN = UUID.fromString("01943000-0000-7000-8000-000000000001");
  private static final LocalDate FIRST = LocalDate.parse("2026-12-01");
  private static final LocalDate LAST = LocalDate.parse("2027-03-31");

  @ParameterizedTest
  @CsvSource({
    "ZZ301,2027-03-31,1,COVERED",
    "ZZ301,2026-12-01,1,COVERED",
    "ZZ301,2027-03-31,2,NOT_ENOUGH_UNITS",
    "ZZ301,2027-04-01,1,EXPIRED",
    "ZZ301,2026-11-30,1,MISSING",
    "ZZ302,2027-03-31,1,MISSING",
    "ZZ999,2027-03-31,1,MISSING",
    "ZZ9990,2027-03-31,1,NOT_NEEDED",
    "ZZ101,2027-03-31,1,NOT_NEEDED"
  })
  void oneUnitOfTwoIsLeft(String code, LocalDate on, int units, Result expected) {
    AuthNeed need = AuthNeed.of(MASKS, List.of(granted(SCAN, 2, 1, LAST)), code, on, units);

    assertThat(need.result()).isEqualTo(expected);
    assertThat(need.authorization()).isEqualTo(isNamed(expected) ? SCAN : null);
    assertThat(need.unitsLeft()).isEqualTo(isNamed(expected) ? 1 : null);
  }

  @Test
  void withoutARequestItIsMissing() {
    assertThat(AuthNeed.of(MASKS, List.of(), "ZZ301", LAST, 1).result()).isEqualTo(Result.MISSING);
  }

  @Test
  void anApprovalOfNoUnitsCoversNothing() {
    List<Granted> none = List.of(granted(SCAN, 0, 0, LAST));

    assertThat(AuthNeed.of(MASKS, none, "ZZ301", LAST, 1).result())
        .isEqualTo(Result.NOT_ENOUGH_UNITS);
  }

  @Test
  void theOneThatEndsFirstIsUsedFirst() {
    UUID later = UUID.fromString("01943000-0000-7000-8000-000000000002");
    UUID endless = UUID.fromString("01943000-0000-7000-8000-000000000003");
    List<Granted> all =
        List.of(
            granted(endless, 9, 0, null),
            granted(later, 9, 0, LAST.plusDays(1)),
            granted(SCAN, 2, 0, LAST));

    assertThat(AuthNeed.of(MASKS, all, "ZZ301", LAST, 2).authorization()).isEqualTo(SCAN);
    assertThat(AuthNeed.of(MASKS, all, "ZZ301", LAST, 3).authorization()).isEqualTo(later);
    assertThat(AuthNeed.of(MASKS, all, "ZZ301", LAST.plusDays(2), 3).authorization())
        .isEqualTo(endless);
  }

  private static boolean isNamed(Result result) {
    return result != Result.MISSING && result != Result.NOT_NEEDED;
  }

  private static Granted granted(UUID id, int approved, int used, LocalDate last) {
    return new Granted(id, "ZZ301", approved, used, new Days(FIRST, last));
  }
}
