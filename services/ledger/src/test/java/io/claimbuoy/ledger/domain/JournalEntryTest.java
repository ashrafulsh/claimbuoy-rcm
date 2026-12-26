package io.claimbuoy.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class JournalEntryTest {

  private static final UUID PRACTICE = UUID.randomUUID();
  private static final UUID LINE = UUID.randomUUID();
  private static final UUID PAYER = UUID.randomUUID();
  private static final LocalDate DAY = LocalDate.of(2026, 12, 26);
  private static final Dimensions INSURED =
      new Dimensions(LINE, UUID.randomUUID(), null, PAYER, null, null, DAY);

  @Test
  void aBalancedEntryKeepsItsLines() {
    List<JournalLine> lines = List.of(receivable(15_000), charges(-15_000));

    JournalEntry entry = entry(lines);

    assertThat(entry.lines()).isEqualTo(lines);
    assertThat(entry.day()).isEqualTo(DAY);
  }

  @Test
  void unbalancedCannotBeBuilt() {
    refused(List.of(receivable(15_000), charges(-14_999)), "sum to 1");
  }

  @Test
  void zeroLineRefused() {
    assertThatThrownBy(() -> charges(0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("nothing");
  }

  @Test
  void oneLineRefused() {
    refused(List.of(), "2 to 5000 lines");
    refused(List.of(receivable(15_000)), "2 to 5000 lines");
  }

  @Test
  void anEntryHasAtMostFiveThousandLines() {
    List<JournalLine> most =
        Collections.nCopies(2_500, List.of(receivable(1), charges(-1))).stream()
            .flatMap(List::stream)
            .toList();
    assertThat(entry(most).lines()).hasSize(5_000);

    refused(
        Collections.nCopies(2_501, List.of(receivable(1), charges(-1))).stream()
            .flatMap(List::stream)
            .toList(),
        "2 to 5000 lines");
  }

  @Test
  void aSumThatRunsAroundTheLargestNumberIsNotZero() {
    refused(
        List.of(
            receivable(Long.MAX_VALUE), receivable(Long.MAX_VALUE), receivable(1), receivable(1)),
        "sum to");
    assertThat(entry(List.of(receivable(Long.MAX_VALUE), charges(-Long.MAX_VALUE))).lines())
        .hasSize(2);
    assertThatThrownBy(() -> charges(Long.MIN_VALUE)).isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0001-01-01", "1989-12-31", "2200-01-01"})
  void aDayFarAwayIsRefused(LocalDate day) {
    List<JournalLine> lines = List.of(receivable(1), charges(-1));
    assertThatThrownBy(() -> entry(day, lines))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("day");
  }

  @ParameterizedTest
  @ValueSource(strings = {"1990-01-01", "2199-12-31"})
  void theFirstAndTheLastDayAreTaken(LocalDate day) {
    assertThat(entry(day, List.of(receivable(1), charges(-1))).day()).isEqualTo(day);
  }

  @ParameterizedTest
  @EnumSource(Account.class)
  void aLineSaysWhoseMoneyItIs(Account account) {
    Dimensions everything =
        new Dimensions(
            LINE,
            UUID.randomUUID(),
            UUID.randomUUID(),
            PAYER,
            UUID.randomUUID(),
            UUID.randomUUID(),
            DAY);
    assertThat(new JournalLine(account, 1, everything).account()).isEqualTo(account);

    if (List.of(
            Account.AR_INSURANCE,
            Account.AR_PATIENT,
            Account.UNAPPLIED_INSURANCE,
            Account.PATIENT_UNAPPLIED,
            Account.PAYER_RECOVERY,
            Account.PAYER_CARRY_FORWARD)
        .contains(account)) {
      assertThatThrownBy(() -> new JournalLine(account, 1, Dimensions.NONE))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining(account.name());
    } else {
      assertThat(new JournalLine(account, 1, Dimensions.NONE).cents()).isOne();
    }
  }

  @ParameterizedTest
  @CsvSource({
    "AR_INSURANCE, true, false, true, true",
    "AR_INSURANCE, true, true, false, true",
    "AR_INSURANCE, false, true, true, true",
    "AR_INSURANCE, true, true, true, false",
    "AR_PATIENT, true, true, false, true",
    "AR_PATIENT, false, true, true, true",
    "AR_PATIENT, true, false, true, false",
    "UNAPPLIED_INSURANCE, true, false, true, true",
    "PATIENT_UNAPPLIED, true, true, false, true"
  })
  void oneMissingPartIsEnoughToRefuse(
      Account account, boolean line, boolean payer, boolean patient, boolean day) {
    Dimensions about =
        new Dimensions(
            line ? LINE : null,
            null,
            null,
            payer ? PAYER : null,
            patient ? UUID.randomUUID() : null,
            null,
            day ? DAY : null);
    boolean complete =
        account == Account.AR_INSURANCE && line && payer && day
            || account == Account.AR_PATIENT && line && patient && day;

    if (complete) {
      assertThat(new JournalLine(account, 1, about).about()).isEqualTo(about);
    } else {
      assertThatThrownBy(() -> new JournalLine(account, 1, about))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void aMirrorTakesEveryLineBack() {
    JournalEntry entry = entry(List.of(receivable(15_000), charges(-15_000)));
    UUID known = UUID.randomUUID();
    LocalDate later = DAY.plusDays(3);

    JournalEntry mirror = entry.mirror(known, EntryKind.CHARGE_VOID, later);

    assertThat(mirror.kind()).isEqualTo(EntryKind.CHARGE_VOID);
    assertThat(mirror.reverses()).isEqualTo(known);
    assertThat(mirror.day()).isEqualTo(later);
    assertThat(mirror.practice()).isEqualTo(PRACTICE);
    assertThat(mirror.source()).isEqualTo(entry.source());
    assertThat(mirror.lines()).containsExactly(receivable(-15_000), charges(15_000));
  }

  @Test
  void anAttemptCountsFromOne() {
    assertThat(new Source(SourceType.ENCOUNTER, LINE, 1).attempt()).isOne();
    assertThatThrownBy(() -> new Source(SourceType.ENCOUNTER, LINE, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @EnumSource(Account.class)
  void anAccountIsFoundByItsCode(Account account) {
    assertThat(Account.of(account.code())).isEqualTo(account);
    assertThat(account.code()).isBetween(1000, 5999);
  }

  @Test
  void anUnknownCodeHasNoAccount() {
    assertThatThrownBy(() -> Account.of(1)).isInstanceOf(IllegalArgumentException.class);
  }

  private static void refused(List<JournalLine> lines, String reason) {
    assertThatThrownBy(() -> entry(lines))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(reason);
  }

  private static JournalLine receivable(long cents) {
    return new JournalLine(Account.AR_INSURANCE, cents, INSURED);
  }

  private static JournalLine charges(long cents) {
    return new JournalLine(Account.CHARGES, cents, INSURED);
  }

  private static JournalEntry entry(List<JournalLine> lines) {
    return entry(DAY, lines);
  }

  private static JournalEntry entry(LocalDate day, List<JournalLine> lines) {
    return new JournalEntry(
        PRACTICE,
        EntryKind.CHARGE,
        day,
        new Source(SourceType.ENCOUNTER, LINE, 1),
        null,
        null,
        lines);
  }
}
