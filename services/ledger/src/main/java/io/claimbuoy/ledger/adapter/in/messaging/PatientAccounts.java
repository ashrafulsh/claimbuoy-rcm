package io.claimbuoy.ledger.adapter.in.messaging;

import io.claimbuoy.ledger.application.PatientAccount;
import io.claimbuoy.ledger.application.PatientAccountStore;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class PatientAccounts implements EventReader {

  private record PatientState(UUID patientId, String number, String status, int version) {}

  private final PatientAccountStore accounts;

  PatientAccounts(PatientAccountStore accounts) {
    this.accounts = accounts;
  }

  @Override
  public String name() {
    return "patient-accounts";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.billing.patient.v1");
  }

  @Override
  public void apply(List<Event> events) {
    List<PatientAccount> changed =
        EventReader.newest(
            events,
            "PatientChanged",
            PatientAccounts::account,
            PatientAccount::patientId,
            PatientAccount::version);
    if (!changed.isEmpty()) {
      accounts.keepNewest(changed);
    }
  }

  private static PatientAccount account(Event event) {
    PatientState patient = event.payload(PatientState.class);
    return new PatientAccount(
        event.practiceId(),
        patient.patientId(),
        patient.number(),
        patient.status(),
        patient.version());
  }
}
