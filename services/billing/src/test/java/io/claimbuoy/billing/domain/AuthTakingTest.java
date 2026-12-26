package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.AuthTaking.Open;
import io.claimbuoy.billing.domain.AuthTaking.Wanted;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthTakingTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 25);
  private static final UUID SOON = new UUID(0, 1);
  private static final UUID LATE = new UUID(0, 2);
  private static final UUID ENDLESS = new UUID(0, 3);

  @Test
  void theOneThatEndsFirstIsUsedFirst() {
    AuthTaking taking =
        AuthTaking.of(
            DAY,
            List.of(new Wanted("ZZ301", 2)),
            List.of(open(ENDLESS, 5, null), open(LATE, 5, 30), open(SOON, 5, 0)));

    assertThat(taking.ofLines()).containsExactly(SOON);
    assertThat(taking.units()).containsExactly(java.util.Map.entry(SOON, 2));
  }

  @Test
  void twoLinesOfOneCodeDoNotTakeTheSameUnits() {
    AuthTaking taking =
        AuthTaking.of(
            DAY,
            List.of(new Wanted("ZZ301", 2), new Wanted("ZZ301", 2), new Wanted("ZZ301", 2)),
            List.of(open(SOON, 3, 1), open(LATE, 2, 2)));

    assertThat(taking.ofLines()).containsExactly(SOON, LATE, null);
    assertThat(taking.units()).containsOnlyKeys(SOON, LATE);
  }

  @Test
  void anotherCodeOrAnotherDayDoesNotCount() {
    AuthTaking taking =
        AuthTaking.of(
            DAY,
            List.of(new Wanted("ZZ302", 1), new Wanted("ZZ301", 1)),
            List.of(
                new Open(SOON, "ZZ301", 9, new Days(DAY.minusDays(9), DAY.minusDays(1))),
                new Open(LATE, "ZZ301", 9, new Days(DAY.plusDays(1), null))));

    assertThat(taking.ofLines()).containsExactly(null, null);
    assertThat(taking.units()).isEmpty();
  }

  @Test
  void aLineIsNeverSplitOverTwo() {
    AuthTaking taking =
        AuthTaking.of(
            DAY, List.of(new Wanted("ZZ301", 4)), List.of(open(SOON, 3, 1), open(LATE, 3, 2)));

    assertThat(taking.units()).isEmpty();
  }

  private static Open open(UUID line, int left, Integer daysLeft) {
    return new Open(
        line,
        "ZZ301",
        left,
        new Days(DAY.minusDays(5), daysLeft == null ? null : DAY.plusDays(daysLeft)));
  }
}
