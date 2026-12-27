package io.claimbuoy.ledger.application;

import java.util.List;
import java.util.UUID;

public interface ClaimRefStore {

  record KnownClaim(
      UUID id,
      UUID practice,
      UUID payer,
      UUID encounter,
      UUID patient,
      int order,
      List<Line> lines) {
    public KnownClaim {
      lines = List.copyOf(lines);
    }
  }

  record Line(
      UUID id,
      UUID chargeLine,
      int no,
      String code,
      List<String> modifiers,
      long chargeCents,
      Long expectedCents) {}

  record KnownNumber(String pcn, UUID practice, UUID claim, int seq, String frequency) {}

  void keep(List<KnownClaim> claims);

  void keepNumbers(List<KnownNumber> numbers);
}
