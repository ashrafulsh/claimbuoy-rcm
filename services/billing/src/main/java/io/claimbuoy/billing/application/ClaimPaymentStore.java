package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.claim.PaidLines;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ClaimPaymentStore {

  record DecidedLine(
      UUID claimLineId,
      long paidCents,
      long allowedCents,
      long patientCents,
      long deniedCents,
      List<String> deniedCodes) {
    public DecidedLine {
      deniedCodes = List.copyOf(deniedCodes);
    }
  }

  record Decision(
      UUID claim,
      String payerNumber,
      LocalDate paidOn,
      long openCents,
      Map<UUID, DecidedLine> lines) {
    public Decision {
      lines = Map.copyOf(lines);
    }
  }

  void keep(Collection<Decision> decisions);

  Map<UUID, List<PaidLines.Line>> linesOf(Collection<UUID> claims);
}
