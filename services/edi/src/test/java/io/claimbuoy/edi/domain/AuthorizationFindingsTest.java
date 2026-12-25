package io.claimbuoy.edi.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.domain.AuthorizationFindings.Line;
import io.claimbuoy.edi.domain.AuthorizationFindings.Period;
import io.claimbuoy.edi.domain.AuthorizationFindings.Said;
import io.claimbuoy.edi.domain.AuthorizationFindings.Service;
import io.claimbuoy.edi.domain.AuthorizationFindings.State;
import io.claimbuoy.edi.domain.AuthorizationFindings.Trouble;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AuthorizationFindingsTest {

  private static final LocalDate FIRST = LocalDate.of(2027, 1, 1);
  private static final LocalDate LAST = LocalDate.of(2027, 3, 31);

  @ParameterizedTest
  @CsvSource({
    "A1, APPROVED,",
    "A2, PARTIAL,",
    "A3, DENIED,",
    "A4, PENDED,",
    "A6, PARTIAL,",
    "CT, FAILED, UNCLEAR",
    "C, FAILED, UNCLEAR",
    "'', FAILED, UNCLEAR"
  })
  void theWordOfThePayerIsTranslated(String action, State state, Trouble trouble) {
    AuthorizationFindings found = AuthorizationFindings.of(said(action, List.of("ZZA1")));

    assertThat(found.state()).isEqualTo(state);
    assertThat(found.trouble()).isEqualTo(trouble);
    assertThat(found.number() != null).isEqualTo(state == State.APPROVED || state == State.PARTIAL);
  }

  @Test
  void anApprovalNeedsExactlyOneNumber() {
    assertThat(troubleWith()).isEqualTo(Trouble.NO_NUMBER);
    assertThat(troubleWith(" ")).isEqualTo(Trouble.NO_NUMBER);
    assertThat(troubleWith("ZZA1", "ZZA2")).isEqualTo(Trouble.TWO_NUMBERS);
    assertThat(troubleWith("ZZA1", " ZZA1 ")).isNull();
    assertThat(troubleWith("ZZ A1")).isEqualTo(Trouble.UNCLEAR);
    assertThat(troubleWith("Z".repeat(51))).isEqualTo(Trouble.UNCLEAR);
  }

  @Test
  void aServiceThatIsDeniedInsideAnApprovalHasNoUnits() {
    AuthorizationFindings found =
        AuthorizationFindings.of(
            said(
                "A1",
                List.of("ZZA1"),
                new Service(line("ZZ301", 2), "A1"),
                new Service(line("ZZ302", 1), "A3")));

    assertThat(found.state()).isEqualTo(State.PARTIAL);
    assertThat(found.lines()).containsExactly(line("ZZ301", 2), new Line("ZZ302", 0, null, null));
  }

  @Test
  void aServiceThatWaitsKeepsTheWholeRequestWaiting() {
    assertThat(
            AuthorizationFindings.of(
                    said(
                        "A2",
                        List.of("ZZA1"),
                        new Service(line("ZZ301", 2), "A1"),
                        new Service(line("ZZ302", 1), "A4")))
                .state())
        .isEqualTo(State.PENDED);
  }

  @Test
  void onlyWordsAboutServicesAreAPart() {
    assertThat(
            AuthorizationFindings.of(
                    said(null, List.of("ZZA1"), new Service(line("ZZ301", 2), "A1")))
                .state())
        .isEqualTo(State.PARTIAL);
    assertThat(
            AuthorizationFindings.of(said(null, List.of(), new Service(line("ZZ301", 2), "A3")))
                .state())
        .isEqualTo(State.DENIED);
  }

  @Test
  void whatContradictsItselfIsUnclear() {
    assertThat(unclear(said("A3", List.of("ZZA1"), new Service(line("ZZ301", 2), "A1")))).isTrue();
    assertThat(unclear(said("A2", List.of("ZZA1"), new Service(line("ZZ301", null), null))))
        .isTrue();
    assertThat(unclear(said("A1", List.of("ZZA1"), new Service(line("ZZ301", null), "A6"))))
        .isTrue();
    assertThat(
            unclear(
                said(
                    "A1",
                    List.of("ZZA1"),
                    new Service(line("ZZ301", 1), null),
                    new Service(line("ZZ301", 1), null))))
        .isTrue();
    assertThat(unclear(said("A1", List.of("ZZA1"), new Service(line("ZZ301", -1), null)))).isTrue();
    assertThat(unclear(said("A1", List.of("ZZA1"), new Service(line("ZZ301", 100_000), null))))
        .isTrue();
    assertThat(
            unclear(
                said("A1", List.of("ZZA1"), new Service(new Line("ZZ301", 1, LAST, FIRST), null))))
        .isTrue();
    assertThat(unclear(said("A1", List.of("ZZA1"), new Service(line("", 1), null)))).isTrue();
    assertThat(
            unclear(
                said(
                    "A1",
                    List.of("ZZA1"),
                    new Service(new Line("ZZ301", 1, LocalDate.of(0, 1, 1), LAST), null))))
        .isTrue();
  }

  @Test
  void aWholePeriodMayNameOnlyOneEnd() {
    assertThat(within(new Period(FIRST, null)).state()).isEqualTo(State.APPROVED);
    assertThat(within(new Period(FIRST, null)).whole()).isEqualTo(new Period(FIRST, null));
    assertThat(within(new Period(null, LAST)).state()).isEqualTo(State.APPROVED);
    assertThat(within(new Period(LAST, FIRST)).trouble()).isEqualTo(Trouble.UNCLEAR);
    assertThat(within(new Period(LocalDate.of(1, 1, 1), null)).trouble())
        .isEqualTo(Trouble.UNCLEAR);
    assertThat(within(new Period(null, LocalDate.of(9999, 1, 1))).trouble())
        .isEqualTo(Trouble.UNCLEAR);
  }

  @Test
  void theDaysOfADeniedServiceDoNotSpoilTheOthers() {
    AuthorizationFindings found =
        AuthorizationFindings.of(
            said(
                "A2",
                List.of("ZZA1"),
                new Service(line("ZZ301", 2), "A1"),
                new Service(new Line("ZZ302", 1, LAST, FIRST), "A3")));

    assertThat(found.state()).isEqualTo(State.PARTIAL);
  }

  private static AuthorizationFindings within(Period whole) {
    return AuthorizationFindings.of(
        new Said("A1", List.of("ZZA1"), List.of(), List.of(), List.of(), List.of(), whole));
  }

  @Test
  void aRefusalKeepsItsReasonAndText() {
    AuthorizationFindings found =
        AuthorizationFindings.of(
            new Said(
                "A1", List.of("ZZA1"), List.of(), List.of(), List.of("72"), List.of("ZZ"), null));

    assertThat(found)
        .isEqualTo(
            new AuthorizationFindings(
                State.FAILED, Trouble.REFUSED, null, "72", List.of("ZZ"), List.of(), null));
  }

  @Test
  void aReasonThatIsATextIsNotACode() {
    assertThat(
            AuthorizationFindings.of(
                    new Said(
                        "A3",
                        List.of(),
                        List.of("", "CALL MR DEMO", "0V"),
                        List.of(),
                        List.of(),
                        List.of(),
                        null))
                .reasonCode())
        .isEqualTo("0V");
  }

  @Test
  void noTextOfThePayerIsInTheLog() {
    assertThat(AuthorizationFindings.of(said("A1", List.of("ZZA1"))).toString())
        .isEqualTo("AuthorizationFindings[APPROVED]");
  }

  private static boolean unclear(Said said) {
    return AuthorizationFindings.of(said).trouble() == Trouble.UNCLEAR;
  }

  private static Trouble troubleWith(String... numbers) {
    return AuthorizationFindings.of(said("A1", List.of(numbers))).trouble();
  }

  private static Line line(String code, Integer units) {
    return new Line(code, units, FIRST, LAST);
  }

  private static Said said(String action, List<String> numbers, Service... services) {
    return new Said(action, numbers, List.of(), List.of(services), List.of(), List.of(), null);
  }
}
