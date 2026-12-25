package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.Coverage.Relationship;
import io.claimbuoy.billing.domain.Coverage.Subscriber;
import io.claimbuoy.billing.domain.Patient.Name;
import io.claimbuoy.billing.domain.Patient.Sex;
import io.claimbuoy.billing.domain.Patient.Status;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CoverageTest {

  private static final LocalDate JUNE_30 = LocalDate.parse("2026-06-30");
  private static final LocalDate JULY_1 = LocalDate.parse("2026-07-01");

  @Test
  void primaryOnDate() {
    Coverage old = self(1, "2026-01-01", "2026-06-30");
    Coverage fresh = self(1, "2026-07-01", null);
    Coverages coverages = of(fresh, old, self(2, "2026-01-01", null));

    assertThat(coverages.primaryOn(JUNE_30)).contains(old);
    assertThat(coverages.primaryOn(JULY_1)).contains(fresh);
    assertThat(coverages.primaryOn(LocalDate.parse("2025-12-31"))).isEmpty();
    assertThat(coverages.on(JULY_1))
        .extracting(coverage -> coverage.terms().order())
        .containsExactly(1, 2);
  }

  @Test
  void whatWasEnteredByMistakeCoversNothing() {
    Coverage wrong =
        new Coverage(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            self(1, "2026-01-01", null).terms(),
            Status.INACTIVE,
            1);

    assertThat(of(wrong).primaryOn(JULY_1)).isEmpty();
    assertThat(of(wrong).firstDayWithoutAnEarlierOne()).isEmpty();
  }

  @Test
  void aSecondWithoutAFirstIsNoticedOnItsFirstDay() {
    Coverage second = self(2, "2026-01-01", null);

    assertThat(of(second).firstDayWithoutAnEarlierOne()).contains(LocalDate.parse("2026-01-01"));
    assertThat(of(second, self(1, "2026-01-01", "2026-06-30")).firstDayWithoutAnEarlierOne())
        .contains(JULY_1);
    assertThat(of(second, self(1, "2025-01-01", null)).firstDayWithoutAnEarlierOne()).isEmpty();
    assertThat(
            of(self(1, "2026-01-01", null), self(3, "2026-07-01", null))
                .firstDayWithoutAnEarlierOne())
        .contains(JULY_1);
  }

  @Test
  void theBirthdayThatComesFirstInTheYearIsHinted() {
    Coverage march = child("1990-03-05");
    Coverage october = child("1980-10-01");

    assertThat(of(october, march).firstByBirthday(JULY_1)).contains(march);
    assertThat(of(march, child("1984-03-05")).firstByBirthday(JULY_1)).isEmpty();
    assertThat(of(march).firstByBirthday(JULY_1)).isEmpty();
    assertThat(of(march, october).firstByBirthday(LocalDate.parse("2025-01-01"))).isEmpty();
  }

  private static Coverages of(Coverage... all) {
    return new Coverages(List.of(all));
  }

  private static Coverage self(int order, String first, String last) {
    return coverage(order, Relationship.SELF, null, first, last);
  }

  private static Coverage child(String birthOfParent) {
    return coverage(
        1,
        Relationship.CHILD,
        new Subscriber(new Name("Ann", "Demo"), LocalDate.parse(birthOfParent), Sex.F),
        "2026-01-01",
        null);
  }

  private static Coverage coverage(
      int order, Relationship relationship, Subscriber subscriber, String first, String last) {
    Days days = new Days(LocalDate.parse(first), last == null ? null : LocalDate.parse(last));
    return new Coverage(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        new Coverage.Terms(UUID.randomUUID(), order, relationship, "ZZM0000001", subscriber, days),
        Status.ACTIVE,
        0);
  }
}
