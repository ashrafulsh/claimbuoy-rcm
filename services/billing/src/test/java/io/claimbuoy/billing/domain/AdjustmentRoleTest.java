package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.AdjustmentRole.Mapping;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdjustmentRoleTest {

  private static final UUID PAYER = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();

  private static final List<Mapping> MAPPINGS =
      List.of(
          mapping(PAYER, AdjustmentGroup.PATIENT, "ZZ016", AdjustmentRole.PATIENT_NONCOVERED),
          mapping(null, AdjustmentGroup.PATIENT, "ZZ016", AdjustmentRole.DENIAL),
          mapping(null, AdjustmentGroup.PROVIDER, "ZZ001", AdjustmentRole.CONTRACTUAL));

  @Test
  void exactRowWins() {
    assertThat(role(PAYER, AdjustmentGroup.PATIENT, "ZZ016"))
        .isEqualTo(AdjustmentRole.PATIENT_NONCOVERED);
    assertThat(role(OTHER, AdjustmentGroup.PATIENT, "ZZ016")).isEqualTo(AdjustmentRole.DENIAL);
  }

  @Test
  void unknownPairIsUnmapped() {
    assertThat(role(PAYER, AdjustmentGroup.PATIENT, "ZZ001")).isEqualTo(AdjustmentRole.UNMAPPED);
    assertThat(role(PAYER, AdjustmentGroup.PROVIDER, "ZZ999")).isEqualTo(AdjustmentRole.UNMAPPED);
  }

  private static AdjustmentRole role(UUID payer, AdjustmentGroup group, String reason) {
    return AdjustmentRole.of(MAPPINGS, payer, group, reason);
  }

  private static Mapping mapping(
      UUID payer, AdjustmentGroup group, String reason, AdjustmentRole role) {
    return new Mapping(UUID.randomUUID(), payer, null, group, reason, role, 0);
  }
}
