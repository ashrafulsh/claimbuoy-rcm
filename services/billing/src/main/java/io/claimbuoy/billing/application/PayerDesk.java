package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.EligibilityCheck;
import io.claimbuoy.billing.domain.EligibilityCheck.Findings;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.Practice;
import java.util.List;
import java.util.UUID;

public interface PayerDesk {

  final class Silent extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public Silent(Throwable cause) {
      super("the payer does not answer now", cause);
    }
  }

  record Question(
      EligibilityCheck check, Coverage coverage, Patient patient, Payer payer, Practice practice) {

    public Coverage.Subscriber subscriber() {
      return coverage.holder(patient);
    }

    public Coverage.Subscriber dependent() {
      return coverage.dependent(patient);
    }
  }

  record Words(String memberId, List<String> texts) {
    public Words {
      texts = List.copyOf(texts);
    }

    @Override
    public String toString() {
      return "Words[" + texts.size() + "]";
    }
  }

  Findings ask(Question question);

  Words words(UUID check);

  void askLater(List<EligibilityCheck> checks);
}
