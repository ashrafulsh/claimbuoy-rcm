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
      Long paidCents,
      Long allowedCents,
      Long patientCents,
      Long deniedCents,
      List<String> deniedCodes) {
    public DecidedLine {
      deniedCodes = deniedCodes == null ? null : List.copyOf(deniedCodes);
    }

    public DecidedLine undecided() {
      return new DecidedLine(claimLineId, null, null, null, null, null);
    }
  }

  enum Said {
    DECIDES,
    TAKES_AWAY,
    LEAVES
  }

  record Decision(
      UUID claim,
      String payerNumber,
      LocalDate paidOn,
      long openCents,
      Map<UUID, DecidedLine> lines,
      Said said) {
    public Decision {
      lines = Map.copyOf(lines);
    }

    boolean endsTheClaim() {
      return openCents == 0
          && lines.values().stream().noneMatch(line -> line.allowedCents() == null);
    }
  }

  void keep(Collection<Decision> decisions);

  void undecided(Collection<UUID> claims);

  Map<UUID, List<PaidLines.Line>> linesOf(Collection<UUID> claims);
}
