package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.PriorAuth.Answer;
import io.claimbuoy.billing.domain.PriorAuth.Asked;
import io.claimbuoy.billing.domain.PriorAuth.Ends;
import io.claimbuoy.billing.domain.PriorAuth.Granted;
import io.claimbuoy.billing.domain.PriorAuth.Line;
import io.claimbuoy.billing.domain.PriorAuth.Route;
import io.claimbuoy.billing.domain.PriorAuth.State;
import io.claimbuoy.billing.domain.PriorAuth.Trouble;
import io.claimbuoy.billing.domain.PriorAuth.Urgency;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthAnswerTest {

  private static final Days WANTED = new Days(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 3, 31));
  private static final Days GIVEN = new Days(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 2, 28));

  @Test
  void anApprovalWithoutLinesGivesWhatWasAsked() {
    assertThat(settled(State.APPROVED))
        .isEqualTo(
            answer(
                State.APPROVED, new Granted("ZZ301", 2, WANTED), new Granted("ZZ302", 1, WANTED)));
  }

  @Test
  void whatThePayerSaidWinsOverWhatWasAsked() {
    assertThat(settled(State.APPROVED, new Granted("ZZ301", 5, GIVEN)))
        .isEqualTo(
            answer(
                State.APPROVED, new Granted("ZZ301", 5, GIVEN), new Granted("ZZ302", 1, WANTED)));
  }

  @Test
  void fewerUnitsAreAPartEvenWhenThePayerCallsItApproved() {
    assertThat(settled(State.APPROVED, new Granted("ZZ301", 1, null)))
        .isEqualTo(
            answer(
                State.PARTIAL, new Granted("ZZ301", 1, WANTED), new Granted("ZZ302", 1, WANTED)));
  }

  @Test
  void inAPartALineThatIsNotNamedWasNotGiven() {
    assertThat(settled(State.PARTIAL, new Granted("ZZ301", null, GIVEN)))
        .isEqualTo(
            answer(State.PARTIAL, new Granted("ZZ301", 2, GIVEN), new Granted("ZZ302", 0, null)));
  }

  @Test
  void anApprovalOfNothingIsNoApproval() {
    Answer nothing =
        settled(State.APPROVED, new Granted("ZZ301", 0, null), new Granted("ZZ302", 0, null));

    assertThat(nothing.state()).isEqualTo(State.FAILED);
    assertThat(nothing.trouble()).isEqualTo(Trouble.UNCLEAR);
    assertThat(nothing.number()).isNull();
    assertThat(settled(State.PARTIAL).state()).isEqualTo(State.FAILED);
  }

  @Test
  void aDenialGivesNothing() {
    assertThat(settled(State.DENIED, new Granted("ZZ301", 2, GIVEN)))
        .isEqualTo(
            answer(State.DENIED, new Granted("ZZ301", 0, null), new Granted("ZZ302", 0, null)));
  }

  @Test
  void aCodeThatWasNotAskedMakesTheAnswerUnclear() {
    Answer other =
        settled(State.APPROVED, new Granted("ZZ301", 2, GIVEN), new Granted("ZZ999", 9, GIVEN));

    assertThat(other.state()).isEqualTo(State.FAILED);
    assertThat(other.trouble()).isEqualTo(Trouble.UNCLEAR);
    assertThat(other.number()).isNull();
  }

  @Test
  void theDaysOfTheWholeAnswerHoldForALineWithoutItsOwn() {
    Answer said =
        new Answer(
            State.APPROVED,
            "ZZA1",
            null,
            null,
            false,
            List.of(new Granted("ZZ301", 2, WANTED)),
            new Ends(GIVEN.first(), GIVEN.last()));

    assertThat(auth().settled(said))
        .isEqualTo(
            answer(
                State.APPROVED, new Granted("ZZ301", 2, WANTED), new Granted("ZZ302", 1, GIVEN)));
  }

  @Test
  void anEndThatThePayerDidNotNameIsTheOneThatWasAsked() {
    LocalDate later = WANTED.first().plusDays(14);

    assertThat(within(new Ends(later, null)).lines().getFirst().valid())
        .isEqualTo(new Days(later, WANTED.last()));
    assertThat(within(new Ends(null, GIVEN.last())).lines().getFirst().valid())
        .isEqualTo(new Days(WANTED.first(), GIVEN.last()));
  }

  @Test
  void aPeriodThatStartsAfterTheDaysThatWereAskedIsUnclear() {
    Answer late = within(new Ends(WANTED.last().plusDays(1), null));

    assertThat(late.state()).isEqualTo(State.FAILED);
    assertThat(late.trouble()).isEqualTo(Trouble.UNCLEAR);
  }

  @Test
  void aPeriodThatMissesADeniedLineStillHoldsForTheOthers() {
    Answer said =
        new Answer(
            State.APPROVED,
            "ZZA1",
            null,
            null,
            false,
            List.of(new Granted("ZZ301", 2, WANTED), new Granted("ZZ302", 0, null)),
            new Ends(WANTED.last().plusDays(1), null));

    assertThat(auth().settled(said).state()).isEqualTo(State.PARTIAL);
  }

  private static Answer within(Ends whole) {
    return auth().settled(new Answer(State.APPROVED, "ZZA1", null, null, false, List.of(), whole));
  }

  @Test
  void aPartThatHoldsEverythingIsWhole() {
    assertThat(
            settled(State.PARTIAL, new Granted("ZZ301", 2, null), new Granted("ZZ302", 1, WANTED))
                .state())
        .isEqualTo(State.APPROVED);
    assertThat(
            settled(State.PARTIAL, new Granted("ZZ301", 2, GIVEN), new Granted("ZZ302", 1, null))
                .state())
        .isEqualTo(State.PARTIAL);
  }

  private static Answer settled(State state, Granted... lines) {
    return auth().settled(answer(state, lines));
  }

  private static PriorAuth auth() {
    return new PriorAuth(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        Urgency.STANDARD,
        Route.X12_278,
        State.SENT,
        "ZZTRACE0000000000001",
        0,
        Instant.EPOCH,
        Instant.EPOCH,
        null,
        null,
        null,
        null,
        false,
        List.of(line("ZZ301", 2), line("ZZ302", 1)),
        1);
  }

  private static Line line(String code, int units) {
    return new Line(new Asked(code, units, WANTED), null, 0, null);
  }

  private static Answer answer(State state, Granted... lines) {
    return new Answer(state, "ZZA1", null, null, false, List.of(lines), null);
  }
}
