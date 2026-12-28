package io.claimbuoy.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LineUndoTest {

  private static final UUID LINE = UUID.randomUUID();
  private static final UUID FIRST = UUID.randomUUID();
  private static final UUID SECOND = UUID.randomUUID();
  private static final UUID PATIENT = UUID.randomUUID();
  private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

  private static JournalLine at(Account account, UUID payer, long cents) {
    return new JournalLine(
        account, cents, new Dimensions(LINE, null, null, payer, PATIENT, null, DAY));
  }

  private static Move move(EntryKind kind, long cents, JournalLine... lines) {
    return new Move(UUID.randomUUID(), kind, LINE, cents, List.of(lines));
  }

  private static Move move(long cents, Account from, UUID payer, Account to, UUID next) {
    return move(EntryKind.TRANSFER, cents, at(from, payer, -cents), at(to, next, cents));
  }

  private static final List<JournalLine> GV_01 =
      List.of(
          at(Account.ERA_CLEARING, FIRST, 8_000),
          at(Account.CONTRACTUAL, FIRST, 5_000),
          at(Account.AR_PATIENT, FIRST, 2_000),
          at(Account.AR_INSURANCE, FIRST, -15_000));

  @Test
  void aDeniedClaimMovedToThePatientComesBack() {
    Move gv20 = move(15_000, Account.AR_INSURANCE, FIRST, Account.AR_PATIENT, FIRST);

    assertThat(LineUndo.of(LINE, FIRST, List.of(), List.of(gv20))).containsExactly(gv20);
  }

  @Test
  void whatThePatientOwedComesBackFromTheNextPayer() {
    Move gv21 = move(2_000, Account.AR_PATIENT, FIRST, Account.AR_INSURANCE, SECOND);

    assertThat(LineUndo.of(LINE, FIRST, GV_01, List.of(gv21))).containsExactly(gv21);
  }

  @Test
  void aDeniedClaimMovedToTheNextPayerComesBack() {
    Move gv22 = move(15_000, Account.AR_INSURANCE, FIRST, Account.AR_INSURANCE, SECOND);

    assertThat(LineUndo.of(LINE, FIRST, List.of(), List.of(gv22))).containsExactly(gv22);
  }

  @Test
  void whatAnotherPayerMovedStays() {
    Move others = move(1_000, Account.AR_INSURANCE, SECOND, Account.WRITE_OFF, SECOND);

    assertThat(LineUndo.of(LINE, FIRST, GV_01, List.of(others))).isEmpty();
  }

  @Test
  void chain() {
    Move toSecond = move(2_000, Account.AR_PATIENT, FIRST, Account.AR_INSURANCE, SECOND);
    Move toPatient = move(500, Account.AR_INSURANCE, SECOND, Account.AR_PATIENT, SECOND);
    Move credit =
        move(
            EntryKind.TRANSFER,
            300,
            at(Account.AR_PATIENT, null, 300),
            at(Account.PATIENT_UNAPPLIED, null, -300));

    assertThat(LineUndo.of(LINE, FIRST, GV_01, List.of(toSecond, toPatient, credit)))
        .containsExactly(credit, toPatient, toSecond);
  }

  @Test
  void aWriteOffComesBack() {
    Move gone =
        move(
            EntryKind.WRITE_OFF,
            15_000,
            at(Account.WRITE_OFF, FIRST, 15_000),
            at(Account.AR_INSURANCE, FIRST, -15_000));

    assertThat(LineUndo.of(LINE, FIRST, List.of(), List.of(gone))).containsExactly(gone);
    assertThat(gone.undone())
        .extracting(line -> line.account().code() + " " + line.cents())
        .containsExactly("4200 -15000", "1100 15000");
  }

  @Test
  void onlyWhatIsLeftOfAMoveComesBack() {
    Move half =
        new Move(
            UUID.randomUUID(),
            EntryKind.TRANSFER,
            LINE,
            700,
            List.of(
                at(Account.AR_PATIENT, FIRST, -2_000), at(Account.AR_INSURANCE, SECOND, 2_000)));

    assertThat(half.undone()).extracting(JournalLine::cents).containsExactly(700L, -700L);
  }
}
