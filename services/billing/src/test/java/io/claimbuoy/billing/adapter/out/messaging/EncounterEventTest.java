package io.claimbuoy.billing.adapter.out.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.adapter.out.messaging.EncounterMessages.EncounterFinalized;
import io.claimbuoy.billing.adapter.out.messaging.EncounterMessages.Payer;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Coverage.Relationship;
import io.claimbuoy.billing.domain.Coverage.Terms;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.KeptLine;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.billing.domain.Patient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EncounterEventTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 25);
  private static final KeptLine LINE = new KeptLine(UUID.randomUUID(), false, null);

  @Test
  void everyCoverageHasItsPayer() {
    Coverage first = coverage(1);
    Coverage second = coverage(2);

    EncounterFinalized sent =
        EncounterMessages.payload(visit(first.id()), List.of(first, second), 2_500L);

    assertThat(sent.coverages())
        .containsExactly(
            new Payer(1, first.id(), first.terms().payerId()),
            new Payer(2, second.id(), second.terms().payerId()));
    assertThat(sent.estimateCents()).isEqualTo(2_500L);
  }

  @Test
  void selfPayHasNoCoverage() {
    EncounterFinalized sent = EncounterMessages.payload(visit(null), List.of(), null);

    assertThat(sent.coverages()).isEmpty();
    assertThat(sent.lines())
        .containsExactly(new EncounterMessages.Line(LINE.id(), "ZZ101", List.of("Z1"), 2, 15_000));
  }

  private static Encounter visit(UUID coverage) {
    return new Encounter(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        new Charges(
            DAY,
            "11",
            List.of("ZD100"),
            List.of(new WantedLine("ZZ101", List.of("Z1"), 2, 15_000L, List.of(1)))),
        List.of(LINE),
        coverage,
        coverage == null,
        Encounter.State.FINALIZED,
        null,
        null,
        Instant.parse("2026-12-25T18:00:00Z"),
        null,
        2);
  }

  private static Coverage coverage(int order) {
    return new Coverage(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        new Terms(
            UUID.randomUUID(),
            order,
            Relationship.SELF,
            "ZZM0000001",
            null,
            new Days(DAY.minusYears(1), null)),
        Patient.Status.ACTIVE,
        1);
  }
}
