package io.claimbuoy.billing.adapter.out.messaging;

import io.claimbuoy.billing.application.PatientEvents;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.platform.crypto.SealedPayload;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class PatientMessages implements PatientEvents {

  private static final String TOPIC = "cb.billing.patient.v1";
  private static final String PATIENT = "PatientChanged";
  private static final String COVERAGE = "CoverageChanged";

  private record PatientChanged(
      UUID patientId,
      String number,
      int birthYear,
      Patient.Status status,
      int version,
      String sealed) {}

  private record CoverageChanged(
      UUID coverageId,
      UUID patientId,
      UUID payerId,
      int order,
      LocalDate firstDay,
      LocalDate lastDay,
      Patient.Status status,
      int version,
      String sealed) {}

  private final Outbox outbox;
  private final SealedPayload sealed;

  PatientMessages(Outbox outbox, SealedPayload sealed) {
    this.outbox = outbox;
    this.sealed = sealed;
  }

  @Override
  public void changed(Patient patient) {
    Patient.Details details = patient.details();
    outbox.publish(
        List.of(
            new Message(
                TOPIC,
                PATIENT,
                patient.id(),
                patient.practiceId(),
                new PatientChanged(
                    patient.id(),
                    patient.number(),
                    details.birthDate().getYear(),
                    patient.status(),
                    patient.version(),
                    sealed.seal(
                        PATIENT,
                        patient.id(),
                        Map.of(
                            "firstName", details.name().first(),
                            "lastName", details.name().last(),
                            "birthDate", details.birthDate().toString()))))));
  }

  @Override
  public void changed(List<Coverage> coverages) {
    if (coverages.isEmpty()) {
      return;
    }
    outbox.publish(coverages.stream().map(this::message).toList());
  }

  private Message message(Coverage coverage) {
    Coverage.Terms terms = coverage.terms();
    return new Message(
        TOPIC,
        COVERAGE,
        coverage.id(),
        coverage.practiceId(),
        new CoverageChanged(
            coverage.id(),
            coverage.patientId(),
            terms.payerId(),
            terms.order(),
            terms.effective().first(),
            terms.effective().last(),
            coverage.status(),
            coverage.version(),
            sealed.seal(COVERAGE, coverage.id(), Map.of("memberId", terms.memberId()))));
  }
}
