package io.claimbuoy.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.ledger.domain.ChargedVisit.ChargedLine;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChargedVisitTest {

  private static final UUID PRACTICE = UUID.randomUUID();
  private static final UUID ENCOUNTER = UUID.randomUUID();
  private static final UUID PAYER = UUID.randomUUID();
  private static final UUID ACCOUNT = UUID.randomUUID();
  private static final UUID FIRST = UUID.randomUUID();
  private static final UUID SECOND = UUID.randomUUID();
  private static final LocalDate SERVED = LocalDate.of(2026, 12, 20);
  private static final LocalDate FINAL = LocalDate.of(2026, 12, 26);

  @Test
  void theCaseGv01IsOneReceivableAgainstCharges() {
    JournalEntry entry = visit(PAYER, null, new ChargedLine(FIRST, 15_000)).entry(FINAL);

    assertThat(entry.kind()).isEqualTo(EntryKind.CHARGE);
    assertThat(entry.practice()).isEqualTo(PRACTICE);
    assertThat(entry.day()).isEqualTo(FINAL);
    assertThat(entry.source()).isEqualTo(new Source(SourceType.ENCOUNTER, ENCOUNTER, 1));
    assertThat(entry.reverses()).isNull();
    assertThat(entry.lines())
        .containsExactly(
            new JournalLine(
                Account.AR_INSURANCE,
                15_000,
                new Dimensions(FIRST, ENCOUNTER, null, PAYER, null, null, SERVED)),
            new JournalLine(
                Account.CHARGES,
                -15_000,
                new Dimensions(null, ENCOUNTER, null, PAYER, null, null, SERVED)));
  }

  @Test
  void aPatientWithoutCoverageOwesTheChargeHerself() {
    JournalEntry entry = visit(null, ACCOUNT, new ChargedLine(FIRST, 9_900)).entry(FINAL);

    assertThat(entry.lines().getFirst())
        .isEqualTo(
            new JournalLine(
                Account.AR_PATIENT,
                9_900,
                new Dimensions(FIRST, ENCOUNTER, null, null, ACCOUNT, null, SERVED)));
    assertThat(entry.lines().getLast().cents()).isEqualTo(-9_900);
  }

  @Test
  void everyLineWithMoneyIsOpenOnItsOwn() {
    JournalEntry entry =
        visit(
                PAYER,
                null,
                new ChargedLine(FIRST, 15_000),
                new ChargedLine(UUID.randomUUID(), 0),
                new ChargedLine(SECOND, 2_500))
            .entry(FINAL);

    assertThat(entry.lines())
        .extracting(JournalLine::cents)
        .containsExactly(15_000L, 2_500L, -17_500L);
    assertThat(entry.lines())
        .extracting(line -> line.about().chargeLine())
        .containsExactly(FIRST, SECOND, null);
  }

  @Test
  void aVisitThatCostsNothingHasNoEntry() {
    ChargedVisit free = visit(PAYER, null, new ChargedLine(FIRST, 0));

    assertThat(free.isFree()).isTrue();
    assertThat(visit(PAYER, null, new ChargedLine(FIRST, 1)).isFree()).isFalse();
    assertThatThrownBy(() -> free.entry(FINAL)).isInstanceOf(IllegalArgumentException.class);
  }

  private static ChargedVisit visit(UUID payer, UUID account, ChargedLine... lines) {
    return new ChargedVisit(ENCOUNTER, PRACTICE, payer, account, SERVED, List.of(lines));
  }
}
