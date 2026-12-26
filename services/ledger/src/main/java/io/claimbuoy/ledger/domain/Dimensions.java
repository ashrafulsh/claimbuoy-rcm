package io.claimbuoy.ledger.domain;

import java.time.LocalDate;
import java.util.UUID;

public record Dimensions(
    UUID chargeLine,
    UUID encounter,
    UUID claim,
    UUID payer,
    UUID patientAccount,
    UUID remittance,
    LocalDate serviceDate) {

  public static final Dimensions NONE = new Dimensions(null, null, null, null, null, null, null);
}
