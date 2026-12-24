package io.claimbuoy.edge.adapter.in.web;

import io.claimbuoy.edge.adapter.out.billing.SessionEvents;
import io.claimbuoy.edge.config.EdgeSettings;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.ClientAuthorizationException;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebSession;
import reactor.core.publisher.Mono;

@Component
class TokenRelay implements GlobalFilter {

  private static final Logger LOG = LoggerFactory.getLogger(TokenRelay.class);
  private static final Duration PATIENCE = Duration.ofSeconds(3);
  private static final List<String> STAY_HERE =
      List.of(HttpHeaders.COOKIE, BrowserSecurity.CSRF_HEADER, SessionEvents.TENANT);

  private final ReactiveOAuth2AuthorizedClientManager tokens;
  private final ServerOAuth2AuthorizedClientRepository kept;
  private final Clock clock;

  TokenRelay(
      ReactiveOAuth2AuthorizedClientManager tokens,
      ServerOAuth2AuthorizedClientRepository kept,
      Clock clock) {
    this.tokens = tokens;
    this.kept = kept;
    this.clock = clock;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    return exchange
        .getPrincipal()
        .cast(Authentication.class)
        .flatMap(person -> token(person, exchange))
        .switchIfEmpty(Mono.error(Problems::signInFirst))
        .flatMap(
            held ->
                chain.filter(
                    exchange
                        .mutate()
                        .request(
                            request ->
                                request.headers(
                                    headers -> {
                                      STAY_HERE.forEach(headers::remove);
                                      headers.set(
                                          SessionEvents.ADDRESS, Limits.addressOf(exchange));
                                      headers.setBearerAuth(held.getAccessToken().getTokenValue());
                                    }))
                        .build()));
  }

  private Mono<OAuth2AuthorizedClient> token(Authentication person, ServerWebExchange exchange) {
    return tokens
        .authorize(
            OAuth2AuthorizeRequest.withClientRegistrationId(EdgeSettings.PROVIDER)
                .principal(person)
                .attribute(ServerWebExchange.class.getName(), exchange)
                .build())
        .timeout(PATIENCE)
        .onErrorResume(
            ClientAuthorizationException.class,
            refused ->
                OAuth2ErrorCodes.INVALID_GRANT.equals(refused.getError().getErrorCode())
                    ? exchange.getSession().flatMap(WebSession::invalidate).then(Mono.empty())
                    : Mono.error(refused))
        .onErrorResume(outage -> untilItsEnd(person, exchange, outage));
  }

  private Mono<OAuth2AuthorizedClient> untilItsEnd(
      Authentication person, ServerWebExchange exchange, Throwable outage) {
    LOG.atWarn()
        .addKeyValue("failure", outage.getClass().getSimpleName())
        .log("a token cannot be renewed");
    return kept.<OAuth2AuthorizedClient>loadAuthorizedClient(
            EdgeSettings.PROVIDER, person, exchange)
        .filter(held -> clock.instant().isBefore(held.getAccessToken().getExpiresAt()))
        .switchIfEmpty(Mono.error(Problems::signInUnavailable));
  }
}
