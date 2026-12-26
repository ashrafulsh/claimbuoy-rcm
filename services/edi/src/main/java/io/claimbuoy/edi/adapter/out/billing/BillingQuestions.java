package io.claimbuoy.edi.adapter.out.billing;

import io.claimbuoy.edi.application.AuthorizationQuestions;
import io.claimbuoy.edi.application.Questions;
import io.claimbuoy.edi.application.StatusQuestions;
import io.claimbuoy.x12.AuthorizationRequest;
import io.claimbuoy.x12.Claim;
import io.claimbuoy.x12.EligibilityQuestion;
import io.claimbuoy.x12.StatusQuestion;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class BillingQuestions implements Questions, AuthorizationQuestions, StatusQuestions {

  private record Person(String firstName, String lastName, LocalDate birthDate, String sex) {

    Claim.Person asked() {
      return new Claim.Person(lastName, firstName, "", birthDate, sex, null);
    }
  }

  private record Asked(
      UUID checkId,
      UUID practiceId,
      String trace,
      UUID payerId,
      String payerName,
      String payerCode,
      String providerName,
      String npi,
      String memberId,
      Person subscriber,
      Person patient,
      String serviceType,
      LocalDate onDate) {}

  private record Performer(String firstName, String lastName, String npi) {}

  private record Line(String code, int units, LocalDate firstDay, LocalDate lastDay) {}

  private record Authorization(
      UUID practiceId,
      String trace,
      Route route,
      boolean urgent,
      UUID payerId,
      String payerName,
      String payerCode,
      String providerName,
      String npi,
      Performer performer,
      String memberId,
      Person subscriber,
      Person patient,
      List<Line> lines) {}

  private record Status(
      UUID practiceId,
      String trace,
      UUID payerId,
      String payerName,
      String payerCode,
      String providerName,
      String npi,
      String patientControlNumber,
      String payerClaimNumber,
      String memberId,
      Person subscriber,
      Person patient,
      long chargeCents,
      LocalDate firstDay,
      LocalDate lastDay) {}

  private final BillingClient billing;

  BillingQuestions(BillingClient billing) {
    this.billing = billing;
  }

  @Override
  public Wish of(UUID check) {
    Asked asked = billing.get("/internal/v1/eligibility-checks/{id}/question", check, Asked.class);
    return new Wish(
        asked.checkId(),
        asked.practiceId(),
        asked.payerId(),
        new EligibilityQuestion(
            asked.payerName(),
            asked.payerCode(),
            asked.providerName(),
            asked.npi(),
            asked.trace(),
            asked.memberId(),
            asked.subscriber().asked(),
            asked.patient() == null ? null : asked.patient().asked(),
            asked.serviceType(),
            asked.onDate()));
  }

  @Override
  public StatusQuestions.Asked status(UUID inquiry) {
    Status asked =
        billing.get("/internal/v1/status-inquiries/{id}/question", inquiry, Status.class);
    return new StatusQuestions.Asked(
        asked.practiceId(),
        asked.payerId(),
        new StatusQuestion(
            asked.payerName(),
            asked.payerCode(),
            asked.providerName(),
            asked.npi(),
            asked.trace(),
            asked.patientControlNumber(),
            asked.payerClaimNumber(),
            asked.memberId(),
            asked.subscriber().asked(),
            asked.patient() == null ? null : asked.patient().asked(),
            asked.chargeCents(),
            asked.firstDay(),
            asked.lastDay()));
  }

  @Override
  public AuthorizationQuestions.Asked authorization(UUID id) {
    Authorization asked =
        billing.get("/internal/v1/prior-auths/{id}/question", id, Authorization.class);
    return new AuthorizationQuestions.Asked(
        asked.practiceId(),
        asked.payerId(),
        asked.route(),
        new AuthorizationRequest(
            asked.payerName(),
            asked.payerCode(),
            asked.providerName(),
            asked.npi(),
            new AuthorizationRequest.Performer(
                asked.performer().lastName(),
                asked.performer().firstName(),
                asked.performer().npi()),
            asked.trace(),
            asked.memberId(),
            asked.subscriber().asked(),
            asked.patient() == null ? null : asked.patient().asked(),
            asked.urgent(),
            asked.lines().stream()
                .map(
                    line ->
                        new AuthorizationRequest.Service(
                            line.code(), line.units(), line.firstDay(), line.lastDay()))
                .toList()));
  }
}
