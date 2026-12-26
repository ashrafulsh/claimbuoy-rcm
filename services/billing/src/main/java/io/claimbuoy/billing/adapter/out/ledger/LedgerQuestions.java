package io.claimbuoy.billing.adapter.out.ledger;

import io.claimbuoy.billing.application.JournalDesk;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import io.claimbuoy.platform.web.ServiceToken;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class LedgerQuestions implements JournalDesk {

  private record Question(UUID encounterId) {}

  private static final Logger LOG = LoggerFactory.getLogger(LedgerQuestions.class);

  private final RestClient ledger;
  private final ServiceToken token;

  LedgerQuestions(
      RestClient.Builder clients,
      @Value("${claimbuoy.journal}") String address,
      @Value("${claimbuoy.accounts.address}") String accounts,
      @Value("${claimbuoy.accounts.secret}") String secret,
      Clock clock) {
    this.ledger = clients.clone().baseUrl(address).build();
    this.token =
        new ServiceToken(
            clients, accounts + "/realms/claimbuoy", "claimbuoy-billing", secret, clock);
  }

  @Override
  public Answer mayVoid(UUID encounter) {
    try {
      return ledger
          .post()
          .uri("/internal/v1/void-checks")
          .headers(headers -> headers.setBearerAuth(token.get()))
          .header("X-CB-Tenant", TenantContext.require().tenant().toString())
          .body(new Question(encounter))
          .retrieve()
          .requiredBody(Answer.class);
    } catch (RestClientException away) {
      LOG.warn("the journal cannot be asked about a visit", away);
      throw Problems.refusal(
          HttpStatus.SERVICE_UNAVAILABLE,
          "journal-unavailable",
          "It cannot be checked now whether money was booked on this visit. Try again in a moment.");
    }
  }
}
