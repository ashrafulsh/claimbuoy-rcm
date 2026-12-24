package io.claimbuoy.edge.adapter.in.web;

import io.claimbuoy.edge.adapter.out.keycloak.SignInService;
import io.claimbuoy.edge.config.EdgeSettings;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.server.DefaultServerOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebSession;
import reactor.core.publisher.Mono;

@Component
class LoginStart implements ServerOAuth2AuthorizationRequestResolver {

  private static final String RETURN = "return";
  private static final String KEPT = "cb.return";
  private static final Pattern OWN_PAGE =
      Pattern.compile(
          "/(?!/|api/|auth/|logout/|signin)(?:[A-Za-z0-9/_.~?=&,:+-]|%[0-9A-Fa-f]{2}){0,1000}");

  private final DefaultServerOAuth2AuthorizationRequestResolver requests;
  private final SignInService signIn;
  private final Limits limits;

  LoginStart(ReactiveClientRegistrationRepository services, SignInService signIn, Limits limits) {
    this.requests = new DefaultServerOAuth2AuthorizationRequestResolver(services);
    this.requests.setAuthorizationRequestCustomizer(
        request -> request.additionalParameters(more -> more.put("prompt", "login")));
    this.signIn = signIn;
    this.limits = limits;
  }

  @Override
  public Mono<OAuth2AuthorizationRequest> resolve(ServerWebExchange exchange) {
    return exchange.getRequest().getPath().value().equals(BrowserSecurity.LOGIN)
        ? resolve(exchange, EdgeSettings.PROVIDER)
        : Mono.empty();
  }

  @Override
  public Mono<OAuth2AuthorizationRequest> resolve(ServerWebExchange exchange, String service) {
    return limits
        .countLogin(exchange)
        .then(signIn.isAwake())
        .filter(awake -> awake)
        .switchIfEmpty(Mono.error(Problems::signInUnavailable))
        .then(exchange.getSession())
        .flatMap(
            session -> {
              session.getAttributes().put(KEPT, wanted(exchange));
              return session.save();
            })
        .then(requests.resolve(exchange, service));
  }

  static String returnPage(WebSession session) {
    return Optional.ofNullable((String) session.getAttributes().remove(KEPT)).orElse("/");
  }

  private static String wanted(ServerWebExchange exchange) {
    String page = exchange.getRequest().getQueryParams().getFirst(RETURN);
    return page != null && OWN_PAGE.matcher(page).matches() ? page : "/";
  }
}
