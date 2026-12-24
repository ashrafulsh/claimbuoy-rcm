package io.claimbuoy.edge.adapter.out.billing;

import io.claimbuoy.edge.adapter.out.redis.SignedInSessions;
import io.claimbuoy.edge.config.EdgeSettings;
import io.claimbuoy.edge.domain.SignedIn;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.client.AuthorizedClientServiceReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.InMemoryReactiveOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class SessionEvents {

  public static final String TENANT = "X-CB-Tenant";
  public static final String ADDRESS = "X-CB-Client";

  private static final Logger LOG = LoggerFactory.getLogger(SessionEvents.class);
  private static final Duration PATIENCE = Duration.ofSeconds(3);
  private static final String GATE = "claimbuoy-gate";

  private final WebClient billing;
  private final ReactiveOAuth2AuthorizedClientManager tokens;
  private final SignedInSessions sessions;

  SessionEvents(EdgeSettings settings, SignedInSessions sessions) {
    this.billing = WebClient.create(settings.billing().toString());
    this.tokens = tokensOfTheGate(settings);
    this.sessions = sessions;
  }

  public Mono<Void> signedIn(SignedIn person, String address) {
    return tell(person, address, "SIGNED_IN");
  }

  @Scheduled(fixedDelayString = "${claimbuoy.edge.sign-outs-every:2s}")
  Mono<Void> tellSignOuts() {
    return sessions
        .tellSignOuts((person, address) -> tell(person, address, "SIGNED_OUT"))
        .onErrorResume(
            outage -> {
              LOG.atWarn()
                  .addKeyValue("failure", outage.getClass().getSimpleName())
                  .log("a sign-out is not recorded yet and is sent again");
              return Mono.empty();
            });
  }

  private Mono<Void> tell(SignedIn person, String address, String kind) {
    return tokens
        .authorize(OAuth2AuthorizeRequest.withClientRegistrationId(GATE).principal(GATE).build())
        .flatMap(
            gate ->
                billing
                    .post()
                    .uri("/internal/v1/session-events")
                    .headers(
                        headers -> {
                          headers.setBearerAuth(gate.getAccessToken().getTokenValue());
                          headers.set(TENANT, person.tenant().toString());
                          if (!address.isEmpty()) {
                            headers.set(ADDRESS, address);
                          }
                        })
                    .bodyValue(Map.of("subject", person.subject(), "kind", kind))
                    .retrieve()
                    .toBodilessEntity())
        .timeout(PATIENCE)
        .then();
  }

  private static ReactiveOAuth2AuthorizedClientManager tokensOfTheGate(EdgeSettings settings) {
    var gate =
        new InMemoryReactiveClientRegistrationRepository(
            ClientRegistration.withRegistrationId(GATE)
                .clientId(GATE)
                .clientSecret(settings.secret())
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .tokenUri(settings.signInPath("token"))
                .build());
    return new AuthorizedClientServiceReactiveOAuth2AuthorizedClientManager(
        gate, new InMemoryReactiveOAuth2AuthorizedClientService(gate));
  }
}
