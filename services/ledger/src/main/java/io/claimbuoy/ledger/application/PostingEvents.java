package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.domain.posting.OurClaim;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PostingEvents {

  enum Kind {
    DECISION,
    REVERSAL,
    CORRECTION
  }

  record Decision(
      UUID posting,
      PaidClaim paid,
      OurClaim claim,
      long openCents,
      List<Decided> lines,
      Kind kind,
      boolean isUndeciding) {
    public Decision {
      lines = List.copyOf(lines);
    }

    static Decision of(
        UUID posting, PaidClaim paid, OurClaim claim, long openCents, List<Decided> lines) {
      return new Decision(posting, paid, claim, openCents, lines, Kind.DECISION, false);
    }

    Decision corrects() {
      return new Decision(posting, paid, claim, openCents, lines, Kind.CORRECTION, false);
    }
  }

  void ready(Collection<UUID> remittances);

  void posted(Payment payment, List<Decision> decisions);
}
