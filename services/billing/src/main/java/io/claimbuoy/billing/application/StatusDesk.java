package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimAnswers.Status;
import io.claimbuoy.billing.domain.claim.StatusInquiry;
import io.claimbuoy.billing.domain.claim.StatusInquiry.Trouble;
import java.time.LocalDate;
import java.util.List;

public interface StatusDesk {

  enum Heard {
    ANSWERED,
    UNCLEAR,
    FAILED
  }

  record Findings(
      Heard state,
      Trouble trouble,
      String payerClaimNumber,
      LocalDate date,
      Long paidCents,
      List<Status> statuses) {
    public Findings {
      statuses = statuses == null ? List.of() : List.copyOf(statuses);
    }
  }

  Findings ask(StatusInquiry inquiry);

  void askLater(List<StatusInquiry> inquiries);
}
