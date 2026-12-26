package io.claimbuoy.edi.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.domain.RawFile.Reason;
import io.claimbuoy.edi.domain.Reading.Interchange;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReadingTest {

  private static final Partner.Details PARTNER =
      new Partner.Details(
          "Pebblebrook", List.of(), "CLAIMBUOY", "PAYERSIM", "", 60, Partner.Status.ACTIVE);

  @Test
  void aFileThatWasNotReadToItsEndIsNeverLetThrough() {
    Reading cut = new Reading(List.of(from("PAYERSIM", true)), List.of(), List.of(), 0, true);

    assertThat(cut.trouble(PARTNER, EnumSet.allOf(Reason.class))).contains(Reason.TOO_MANY_PARTS);
    assertThat(Reason.TOO_MANY_PARTS.isForAPerson()).isFalse();
  }

  @Test
  void aFileWithoutAnEnvelopeIsNeverLetThrough() {
    Reading empty = new Reading(List.of(), List.of(), List.of(), 1, false);

    assertThat(empty.trouble(PARTNER, EnumSet.allOf(Reason.class))).contains(Reason.UNREADABLE);
  }

  @Test
  void eachReleaseSkipsOnlyItsOwnCheck() {
    Reading both = new Reading(List.of(from("SOMEBODY", false)), List.of(), List.of(), 1, false);

    assertThat(both.trouble(PARTNER, Set.of())).contains(Reason.UNREADABLE);
    assertThat(both.trouble(PARTNER, Set.of(Reason.UNREADABLE))).contains(Reason.WRONG_PARTNER);
    assertThat(both.trouble(PARTNER, Set.of(Reason.WRONG_PARTNER))).contains(Reason.UNREADABLE);
    assertThat(both.trouble(PARTNER, Set.of(Reason.UNREADABLE, Reason.WRONG_PARTNER))).isEmpty();
  }

  private static Interchange from(String sender, boolean accepted) {
    return new Interchange(
        sender, "CLAIMBUOY", LocalDateTime.of(2026, 12, 25, 10, 15), 7, false, accepted, List.of());
  }
}
