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
      return coverage.terms().subscriber() == null ? person() : coverage.terms().subscriber();
    }

    public Coverage.Subscriber dependent() {
      return coverage.terms().subscriber() == null ? null : person();
    }

    private Coverage.Subscriber person() {
      Patient.Details details = patient.details();
      return new Coverage.Subscriber(details.name(), details.birthDate(), details.sex());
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
