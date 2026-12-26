package io.claimbuoy.billing.domain.scrub;

import static io.claimbuoy.billing.domain.scrub.Subjects.DAY;
import static io.claimbuoy.billing.domain.scrub.Subjects.authorized;
import static io.claimbuoy.billing.domain.scrub.Subjects.covered;
import static io.claimbuoy.billing.domain.scrub.Subjects.line;
import static io.claimbuoy.billing.domain.scrub.Subjects.subject;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.CoveredBy;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Diagnosis;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Line;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Person;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Times;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

class SeedRulesTest {

  private record Case(ScrubSubject fires, ScrubSubject passes, String message) {}

  private static final List<ScrubRule> RULES = rules();
  private static final ScrubSubject RIGHT = subject(line(1, "ZZ101"));

  private static final Map<String, Case> CASES =
      Map.ofEntries(
          entry(
              "BASE-001",
              new Case(
                  with(new Person(46, true, false), new Diagnosis(1, "ZZD01", true), RIGHT),
                  RIGHT,
                  "The birth date or the address of the patient is missing.")),
          entry(
              "BASE-002",
              new Case(
                  subject(odd("ZZ101", true, List.of(), null, false, null, false)),
                  RIGHT,
                  "Line 1: ZZ101 points to no diagnosis.")),
          entry(
              "BASE-003",
              new Case(
                  subject(odd("ZZ999", false, List.of(1), null, false, null, false)),
                  RIGHT,
                  "Line 1: ZZ999 is not a valid code on 2027-01-04.")),
          entry(
              "BASE-004",
              new Case(
                  with(new Person(46, true, true), new Diagnosis(1, "ZZD99", false), RIGHT),
                  RIGHT,
                  "Diagnosis 1: ZZD99 is not a valid code on 2027-01-04.")),
          entry(
              "ELIG-001",
              new Case(
                  subject(seen(null), RIGHT.times(), line(1, "ZZ101")),
                  subject(seen(30), RIGHT.times(), line(1, "ZZ101")),
                  "No answer within 30 days of 2027-01-04 says that the insurance is active.")),
          entry(
              "AUTH-001",
              new Case(
                  subject(authorized(1, "ZZ301", AuthNeed.Result.MISSING, null)),
                  subject(authorized(1, "ZZ301", AuthNeed.Result.COVERED, 2)),
                  "Line 1: ZZ301 needs an authorization.")),
          entry(
              "AUTH-002",
              new Case(
                  subject(authorized(1, "ZZ301", AuthNeed.Result.NOT_ENOUGH_UNITS, 0)),
                  subject(authorized(1, "ZZ301", AuthNeed.Result.COVERED, 2)),
                  "Line 1: 1 units of ZZ301 are more than the authorization has left.")),
          entry(
              "PAIR-001",
              new Case(
                  subject(odd("ZZ102", true, List.of(1), null, false, "ZZ101", false)),
                  RIGHT,
                  "Line 1: ZZ102 is part of ZZ101 on the same day.")),
          entry(
              "UNIT-001",
              new Case(
                  subject(odd("ZZ101", true, List.of(1), 2, true, null, false)),
                  subject(odd("ZZ101", true, List.of(1), 2, false, null, false)),
                  "Line 1: at most 2 units of ZZ101 are paid.")),
          entry(
              "TIME-001",
              new Case(
                  left(-1), left(0), "The payer took claims for this visit until 2027-01-03.")),
          entry(
              "TIME-002",
              new Case(
                  left(9),
                  left(10),
                  "The payer takes this claim until 2027-01-13, 9 days from now.")),
          entry(
              "DUP-001",
              new Case(
                  subject(odd("ZZ101", true, List.of(1), null, false, null, true)),
                  RIGHT,
                  "Line 1: ZZ101 is charged on another visit of the same day.")),
          entry(
              "PAY2-001",
              new Case(
                  subject(covered("ZZPAY02"), RIGHT.times(), line(1, "ZZ201")),
                  subject(covered("ZZPAY02"), RIGHT.times(), line(1, "ZZ201", List.of("Z1"), 1)),
                  "Line 1: ZZPAY02 wants modifier Z1 with ZZ201.")));

  @Test
  void fiftyLinesAndTwoHundredRulesTakeLessThanTwentyMilliseconds() {
    ScrubSubject subject =
        subject(
            IntStream.rangeClosed(1, 50)
                .mapToObj(no -> line(no, "ZZ" + (100 + no), List.of("Z1", "Z2"), no))
                .toArray(Line[]::new));
    List<ScrubRule> rules = Stream.generate(() -> RULES).flatMap(List::stream).limit(200).toList();

    long[] nanos =
        IntStream.range(0, 101)
            .mapToLong(
                run -> {
                  long begun = System.nanoTime();
                  rules.forEach(rule -> rule.findings(subject));
                  return System.nanoTime() - begun;
                })
            .sorted()
            .toArray();

    assertThat(Duration.ofNanos(nanos[50])).isLessThan(Duration.ofMillis(20));
  }

  @TestFactory
  Stream<DynamicTest> everyRuleFiresAndPasses() {
    return RULES.stream().map(rule -> DynamicTest.dynamicTest(rule.code(), () -> check(rule)));
  }

  private static void check(ScrubRule rule) {
    Case known = CASES.get(rule.code());
    assertThat(rule.findings(known.fires()))
        .extracting(ScrubFinding::message)
        .containsExactly(known.message());
    assertThat(rule.findings(known.passes())).isEmpty();
  }

  @Test
  void aRightClaimPassesEveryRuleAndEveryRuleHasACase() {
    assertThat(RULES)
        .extracting(ScrubRule::code)
        .containsExactlyInAnyOrderElementsOf(CASES.keySet());
    assertThat(RULES).allSatisfy(rule -> assertThat(rule.findings(RIGHT)).isEmpty());
  }

  private static CoveredBy seen(Integer days) {
    return new CoveredBy("ZZPAY01", Payer.Kind.COMMERCIAL, 1, Coverage.Relationship.SELF, days);
  }

  private static ScrubSubject left(int days) {
    return subject(covered("ZZPAY01"), new Times(5, DAY.plusDays(days), days), line(1, "ZZ101"));
  }

  private static ScrubSubject with(Person patient, Diagnosis diagnosis, ScrubSubject other) {
    return new ScrubSubject(
        other.payer(),
        other.practice(),
        other.providerNpi(),
        other.taxonomy(),
        patient,
        other.day(),
        other.place(),
        List.of(diagnosis),
        other.lines(),
        other.times(),
        other.frequency());
  }

  private static Line odd(
      String code,
      boolean isValid,
      List<Integer> pointers,
      Integer limit,
      boolean isOver,
      String pair,
      boolean isDuplicate) {
    return new Line(
        1,
        code,
        isValid,
        List.of(),
        3,
        13_500,
        pointers,
        AuthNeed.Result.NOT_NEEDED,
        null,
        limit,
        isOver,
        pair,
        pair != null,
        isDuplicate);
  }

  private static List<ScrubRule> rules() {
    try (InputStream file = SeedRulesTest.class.getResourceAsStream("/scrub/base-rules.json")) {
      return JsonMapper.shared()
          .readValue(file, new TypeReference<List<ScrubRule.Wanted>>() {})
          .stream()
          .map(ScrubRule.Wanted::read)
          .map(
              read -> {
                assertThat(read.faults()).isEmpty();
                return read.rule();
              })
          .toList();
    } catch (IOException failed) {
      throw new UncheckedIOException(failed);
    }
  }
}
