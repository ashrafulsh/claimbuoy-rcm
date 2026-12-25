package io.claimbuoy.edi.adapter.out.billing;

import io.claimbuoy.edi.application.Questions;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.ServiceToken;
import io.claimbuoy.x12.Claim;
import io.claimbuoy.x12.EligibilityQuestion;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class BillingQuestions implements Questions {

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

  private final RestClient billing;
  private final ServiceToken token;

  BillingQuestions(
      RestClient.Builder clients,
      @Value("${claimbuoy.grants.billing}") String address,
      @Value("${claimbuoy.grants.realm}") String realm,
      @Value("${claimbuoy.grants.secret}") String secret,
      Clock clock) {
    this.billing = clients.clone().baseUrl(address).build();
    this.token = new ServiceToken(clients, realm, "claimbuoy-edi", secret, clock);
  }

  @Override
  public Wish of(UUID check) {
    Asked asked =
        billing
            .get()
            .uri("/internal/v1/eligibility-checks/{id}/question", check)
            .headers(headers -> headers.setBearerAuth(token.get()))
            .header("X-CB-Tenant", TenantContext.require().tenant().toString())
            .retrieve()
            .requiredBody(Asked.class);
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
}
