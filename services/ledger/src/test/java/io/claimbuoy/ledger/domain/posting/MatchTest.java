package io.claimbuoy.ledger.domain.posting;

import static io.claimbuoy.ledger.domain.posting.Remits.FIRST;
import static io.claimbuoy.ledger.domain.posting.Remits.SECOND;
import static io.claimbuoy.ledger.domain.posting.Remits.ours;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MatchTest {

  @Test
  void theReferenceWinsOverTheNumber() {
    PaidLine line = line(1, SECOND.reference(), "ZZ999", 1);
    assertThat(match(List.of(FIRST, SECOND), line)).containsExactly(SECOND);
  }

  @Test
  void theReferenceIsTheNumberThatTheClaimFileCarried() {
    OurLine line =
        new OurLine(
            UUID.fromString("00000000-0000-0000-0000-000000000024"),
            UUID.randomUUID(),
            1,
            "ZZ101",
            List.of(),
            1,
            1,
            Remits.SERVED,
            false);
    assertThat(line.reference()).isEqualTo("10");
  }

  @Test
  void theNumberCountsOnlyWithTheSameCode() {
    assertThat(match(List.of(FIRST, SECOND), line(2, null, "ZZ102", 9_000)))
        .containsExactly(SECOND);
    assertThat(match(List.of(FIRST, SECOND), line(2, null, "ZZ999", 9_000))).isNull();
  }

  @Test
  void codeModifiersAndChargeCountWhenOneLineHasThem() {
    assertThat(match(List.of(FIRST, SECOND), line(7, null, "ZZ102", 9_000)))
        .containsExactly(SECOND);
    assertThat(match(List.of(FIRST, SECOND), line(7, null, "ZZ102", 8_999))).isNull();
  }

  @Test
  void anotherModifierIsAnotherLine() {
    PaidLine withModifier = new PaidLine(7, null, "ZZ102", List.of("ZA"), 9_000, 9_000, List.of());
    assertThat(match(List.of(FIRST, SECOND), withModifier)).isNull();
  }

  @Test
  void twoLinesThatLookTheSameAreNoAnswer() {
    List<OurLine> twins = List.of(ours(1, "ZZ101", 15_000), ours(2, "ZZ101", 15_000));
    assertThat(match(twins, line(7, null, "ZZ101", 15_000))).isNull();
    assertThat(match(twins, line(2, null, "ZZ101", 15_000))).containsExactly(twins.getLast());
  }

  @Test
  void anUnknownReferenceFallsBackToTheNumber() {
    assertThat(match(List.of(FIRST), line(1, "UNKNOWN", "ZZ101", 15_000))).containsExactly(FIRST);
  }

  @Test
  void twoAnswersForOneLineAreNoAnswer() {
    PaidLine once = line(1, FIRST.reference(), "ZZ101", 15_000);
    assertThat(match(List.of(FIRST), once, once)).isNull();
  }

  @Test
  void anAnswerWithoutLinesIsNoAnswer() {
    assertThat(match(List.of(FIRST))).isNull();
  }

  private static List<OurLine> match(List<OurLine> ours, PaidLine... lines) {
    return LineMatch.of(List.of(lines), ours).orElse(null);
  }

  private static PaidLine line(int no, String reference, String code, long cents) {
    return new PaidLine(no, reference, code, List.of(), cents, cents, List.of());
  }
}
