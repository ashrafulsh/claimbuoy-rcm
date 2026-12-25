package io.claimbuoy.billing.adapter.out.edi;

import io.claimbuoy.billing.application.AuthorizationDesk;
import io.claimbuoy.billing.application.PayerDesk;
import io.claimbuoy.billing.domain.PriorAuth;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class AuthorizationExchange implements AuthorizationDesk {

  private record Job(UUID authorizationId, String trace, int round) {}

  private record Words(List<String> texts) {}

  private final RestClient quick;
  private final Outbox outbox;

  AuthorizationExchange(ExchangeLine line, Outbox outbox) {
    this.quick = line.at("/internal/v1/authorizations");
    this.outbox = outbox;
  }

  @Override
  public void ask(List<PriorAuth> authorizations, boolean aPersonWaits) {
    outbox.enqueue(
        authorizations.stream()
            .map(
                auth ->
                    new Message(
                            "cb.edi.inquiry",
                            "RequestAuthorization",
                            auth.id(),
                            auth.practiceId(),
                            new Job(auth.id(), auth.trace(), auth.round()))
                        .withPriority(
                            aPersonWaits ? ExchangeDesk.A_PERSON_WAITS : ExchangeDesk.NOBODY_WAITS))
            .toList());
  }

  @Override
  public List<String> texts(UUID authorization) {
    try {
      return quick
          .get()
          .uri("/{id}/words", authorization)
          .retrieve()
          .requiredBody(Words.class)
          .texts();
    } catch (RestClientException away) {
      throw new PayerDesk.Silent(away);
    }
  }
}
