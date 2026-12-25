package io.claimbuoy.edge.adapter.in.web;

import static org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers.pathMatchers;

import io.claimbuoy.edge.adapter.out.billing.SessionEvents;
import io.claimbuoy.edge.adapter.out.keycloak.SignInService;
import io.claimbuoy.edge.adapter.out.redis.SignedInSessions;
import io.claimbuoy.edge.config.EdgeSettings;
import io.claimbuoy.edge.domain.SignedIn;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity.CsrfSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.HeaderSpec;
import org.springframework.security.config.web.server.ServerHttpSecurity.RequestCacheSpec;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.oidc.authentication.logout.OidcLogoutToken;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.WebFilterExchange;
import org.springframework.security.web.server.authentication.ServerAuthenticationFailureHandler;
import org.springframework.security.web.server.authentication.ServerAuthenticationSuccessHandler;
import org.springframework.security.web.server.authentication.logout.ServerLogoutHandler;
import org.springframework.security.web.server.authentication.logout.ServerLogoutSuccessHandler;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.server.csrf.WebSessionServerCsrfTokenRepository;
import org.springframework.security.web.server.firewall.ServerExchangeRejectedHandler;
import org.springframework.security.web.server.firewall.StrictServerWebExchangeFirewall;
import org.springframework.security.web.server.header.ReferrerPolicyServerHttpHeadersWriter.ReferrerPolicy;
import org.springframework.security.web.server.header.StaticServerHttpHeadersWriter;
import org.springframework.security.web.server.header.XFrameOptionsServerHttpHeadersWriter.Mode;
import org.springframework.web.reactive.function.client.WebClientException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.server.WebSession;
import reactor.core.publisher.Mono;

@Configuration(proxyBeanMethods = false)
class BrowserSecurity {

  static final String LOGIN = "/auth/login";
  static final String CALLBACK = "/auth/callback";
  static final String LOGOUT = "/auth/logout";
  static final String CSRF_HEADER = "X-CB-CSRF";

  private static final Logger LOG = LoggerFactory.getLogger(BrowserSecurity.class);
  private static final Duration PATIENCE = Duration.ofSeconds(6);
  private static final String UNAVAILABLE = "/signin?reason=unavailable";
  private static final String SAFE_PAGE =
      "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:;"
          + " object-src 'none'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'";
  private static final Set<HttpMethod> READING =
      Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS);

  @Bean
  StrictServerWebExchangeFirewall ourAddressesOnly(EdgeSettings settings) {
    StrictServerWebExchangeFirewall firewall = new StrictServerWebExchangeFirewall();
    firewall.setAllowedHostnames(settings.names()::contains);
    return firewall;
  }

  @Bean
  ServerExchangeRejectedHandler looksLikeNothing(Problems problems) {
    return (exchange, refused) -> {
      LOG.atInfo()
          .addKeyValue("failure", refused.getClass().getSimpleName())
          .log("a request was refused");
      return problems.handle(
          exchange,
          Problems.refusal(
              HttpStatus.NOT_FOUND, "not-found", "There is nothing at this address for you."));
    };
  }

  @Bean
  @Order(1)
  SecurityWebFilterChain callsOfTheSignInService(
      ServerHttpSecurity http, SignedInSessions sessions) {
    ServerLogoutHandler end =
        (exchange, message) ->
            message.getPrincipal() instanceof OidcLogoutToken token && token.getSessionId() != null
                ? sessions.end(token.getSessionId(), "")
                : Mono.empty();
    return http.securityMatcher(pathMatchers("/logout/**"))
        .headers(BrowserSecurity::safe)
        .csrf(BrowserSecurity::refuseWrites)
        .requestCache(RequestCacheSpec::disable)
        .logout(ServerHttpSecurity.LogoutSpec::disable)
        .authorizeExchange(paths -> paths.anyExchange().denyAll())
        .exceptionHandling(
            refusals ->
                refusals.authenticationEntryPoint(
                    (exchange, refused) -> Mono.error(Problems.signInFirst())))
        .oidcLogout(logout -> logout.backChannel(channel -> channel.logoutHandler(end)))
        .build();
  }

  @Bean
  @Order(2)
  SecurityWebFilterChain callsOfTheBrowser(
      ServerHttpSecurity http,
      EdgeSettings settings,
      LoginStart loginStart,
      Limits limits,
      SignedInSessions sessions,
      SessionEvents events,
      SignInService signIn,
      ServerOAuth2AuthorizedClientRepository tokens,
      MeterRegistry metrics) {
    WebSessionServerCsrfTokenRepository csrfTokens = new WebSessionServerCsrfTokenRepository();
    csrfTokens.setHeaderName(CSRF_HEADER);
    return http.securityMatcher(pathMatchers("/api/**", "/auth/**"))
        .headers(BrowserSecurity::safe)
        .requestCache(RequestCacheSpec::disable)
        .csrf(
            csrf ->
                csrf.csrfTokenRepository(csrfTokens)
                    .csrfTokenRequestHandler(new ServerCsrfTokenRequestAttributeHandler())
                    .accessDeniedHandler((exchange, refused) -> Mono.error(foreignRequest())))
        .addFilterBefore(onlyFromOurPages(settings), SecurityWebFiltersOrder.CSRF)
        .addFilterBefore(BrowserSecurity::callbackInTime, SecurityWebFiltersOrder.CSRF)
        .oauth2Login(
            login ->
                login
                    .authorizationRequestResolver(loginStart)
                    .authenticationMatcher(pathMatchers(CALLBACK))
                    .authenticationSuccessHandler(signedIn(sessions, events, metrics))
                    .authenticationFailureHandler(refused(metrics)))
        .logout(
            logout ->
                logout
                    .requiresLogout(pathMatchers(HttpMethod.POST, LOGOUT))
                    .logoutSuccessHandler(signedOut(sessions, signIn, tokens)))
        .authorizeExchange(paths -> paths.anyExchange().authenticated())
        .exceptionHandling(
            refusals ->
                refusals.authenticationEntryPoint(
                    (exchange, refused) -> Mono.error(Problems.signInFirst())))
        .addFilterAfter(limits::countRequest, SecurityWebFiltersOrder.AUTHORIZATION)
        .build();
  }

  @Bean
  @Order(3)
  SecurityWebFilterChain pagesForEverybody(ServerHttpSecurity http) {
    return http.headers(BrowserSecurity::safe)
        .csrf(BrowserSecurity::refuseWrites)
        .requestCache(RequestCacheSpec::disable)
        .logout(ServerHttpSecurity.LogoutSpec::disable)
        .authorizeExchange(paths -> paths.anyExchange().permitAll())
        .build();
  }

  private static void refuseWrites(CsrfSpec writes) {
    writes.accessDeniedHandler((exchange, refused) -> Mono.error(foreignRequest()));
  }

  private static void safe(HeaderSpec headers) {
    headers
        .contentSecurityPolicy(policy -> policy.policyDirectives(SAFE_PAGE))
        .referrerPolicy(policy -> policy.policy(ReferrerPolicy.NO_REFERRER))
        .frameOptions(frames -> frames.mode(Mode.DENY))
        .hsts(HeaderSpec.HstsSpec::disable)
        .writer(
            StaticServerHttpHeadersWriter.builder()
                .header("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
                .build());
  }

  private static WebFilter onlyFromOurPages(EdgeSettings settings) {
    String ours = settings.address().toString();
    return (exchange, chain) ->
        READING.contains(exchange.getRequest().getMethod())
                || ours.equals(exchange.getRequest().getHeaders().getFirst(HttpHeaders.ORIGIN))
            ? chain.filter(exchange)
            : Mono.error(foreignRequest());
  }

  private static Mono<Void> callbackInTime(ServerWebExchange exchange, WebFilterChain chain) {
    Mono<Void> answer = chain.filter(exchange);
    return exchange.getRequest().getPath().value().equals(CALLBACK)
        ? answer
            .timeout(PATIENCE)
            .onErrorResume(
                outage ->
                    outage instanceof TimeoutException
                        || outage instanceof WebClientException
                        || outage instanceof OAuth2AuthorizationException,
                outage -> {
                  LOG.atWarn()
                      .addKeyValue("failure", outage.getClass().getSimpleName())
                      .log("a login could not be finished");
                  return exchange
                      .getSession()
                      .flatMap(WebSession::invalidate)
                      .then(open(exchange, UNAVAILABLE));
                })
        : answer;
  }

  private static RuntimeException foreignRequest() {
    return Problems.refusal(
        HttpStatus.FORBIDDEN,
        "request-not-ours",
        "This change did not come from an open ClaimBuoy page. Load the page again.");
  }

  private static ServerAuthenticationSuccessHandler signedIn(
      SignedInSessions sessions, SessionEvents events, MeterRegistry metrics) {
    return (exchange, person) -> {
      ServerWebExchange answer = exchange.getExchange();
      Mono<CsrfToken> csrf = answer.getAttribute(CsrfToken.class.getName());
      return csrf.then(answer.getSession())
          .flatMap(
              session -> {
                String page = LoginStart.returnPage(session);
                OidcUser user = (OidcUser) person.getPrincipal();
                SignedIn login =
                    SignedIn.of(
                        session.getId(), user.getClaimAsString("tenant_id"), user.getName());
                return events
                    .signedIn(login, Limits.addressOf(answer))
                    .then(sessions.remember(user.getClaimAsString("sid"), login))
                    .onErrorResume(
                        failure -> session.invalidate().onErrorComplete().then(Mono.error(failure)))
                    .doOnSuccess(
                        done -> metrics.counter("cb.login", "result", "signed-in").increment())
                    .then(Mono.defer(() -> open(answer, page)));
              });
    };
  }

  private static ServerAuthenticationFailureHandler refused(MeterRegistry metrics) {
    return (exchange, refusal) -> {
      LOG.atInfo()
          .addKeyValue("failure", refusal.getClass().getSimpleName())
          .log("a login was refused");
      metrics.counter("cb.login", "result", "refused").increment();
      return open(
          exchange.getExchange(),
          refusal instanceof AuthenticationServiceException
              ? UNAVAILABLE
              : "/signin?reason=failed");
    };
  }

  private static ServerLogoutSuccessHandler signedOut(
      SignedInSessions sessions,
      SignInService signIn,
      ServerOAuth2AuthorizedClientRepository tokens) {
    return (exchange, person) ->
        end(sessions, exchange, person)
            .then(refreshToken(exchange, person, tokens))
            .flatMap(signIn::signOut)
            .then(exchange.getExchange().getSession())
            .flatMap(WebSession::invalidate)
            .doOnSuccess(
                done -> exchange.getExchange().getResponse().setStatusCode(HttpStatus.NO_CONTENT));
  }

  private static Mono<Void> end(
      SignedInSessions sessions, WebFilterExchange exchange, Authentication person) {
    return person.getPrincipal() instanceof OidcUser user
        ? sessions.end(user.getClaimAsString("sid"), Limits.addressOf(exchange.getExchange()))
        : Mono.empty();
  }

  private static Mono<String> refreshToken(
      WebFilterExchange exchange,
      Authentication person,
      ServerOAuth2AuthorizedClientRepository tokens) {
    return person instanceof OAuth2AuthenticationToken
        ? tokens
            .loadAuthorizedClient(EdgeSettings.PROVIDER, person, exchange.getExchange())
            .mapNotNull(held -> held.getRefreshToken())
            .map(token -> token.getTokenValue())
        : Mono.empty();
  }

  private static Mono<Void> open(ServerWebExchange exchange, String page) {
    exchange.getResponse().setStatusCode(HttpStatus.FOUND);
    exchange.getResponse().getHeaders().setLocation(URI.create(page));
    return exchange.getResponse().setComplete();
  }
}
