package io.claimbuoy.platform.web;

import static org.springframework.security.config.Customizer.withDefaults;

import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.tenancy.TenantContext;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URL;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.web.ErrorResponseException;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration(
    beforeName = {
      "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration",
      "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration"
    })
@ConditionalOnWebApplication(type = Type.SERVLET)
class SignInAutoConfiguration {

  private static final Logger LOG = LoggerFactory.getLogger(SignInAutoConfiguration.class);
  private static final Duration CLOCK_DIFFERENCE = Duration.ofSeconds(30);
  private static final Duration KEYS_ARE_FRESH = Duration.ofMinutes(10);
  private static final Duration KEYS_OUTLIVE_AN_OUTAGE = Duration.ofHours(1);
  private static final Duration KEYS_ARE_ASKED_AGAIN = Duration.ofSeconds(5);
  private static final Duration KEY_REQUEST = Duration.ofSeconds(2);
  private static final Set<String> METHODS =
      Set.of("GET", "HEAD", "OPTIONS", "POST", "PUT", "PATCH", "DELETE", "QUERY");
  private static final int KEY_BYTES = 64 * 1024;

  @Bean
  JwtDecoder jwtDecoder(
      @Value("${claimbuoy.sign-in.issuer}") String issuer,
      @Value("${claimbuoy.sign-in.keys}") URL address) {
    int timeout = Math.toIntExact(KEY_REQUEST.toMillis());
    var keys =
        JWKSourceBuilder.<SecurityContext>create(
                address, new DefaultResourceRetriever(timeout, timeout, KEY_BYTES))
            .cache(KEYS_ARE_FRESH.toMillis(), Duration.ofSeconds(15).toMillis())
            .rateLimited(KEYS_ARE_ASKED_AGAIN.toMillis())
            .outageTolerant(KEYS_OUTLIVE_AN_OUTAGE.toMillis())
            .build();
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(keys).build();
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            List.of(new JwtTimestampValidator(CLOCK_DIFFERENCE), new JwtIssuerValidator(issuer))));
    return decoder;
  }

  @Bean
  SecurityFilterChain protectedByToken(
      HttpSecurity http, JsonMapper json, ObjectProvider<Audit> audit) {
    AuthenticationEntryPoint signInFirst =
        (request, response, refused) -> {
          String path = request.getRequestURI();
          if (path.startsWith("/api/") || path.startsWith("/internal/")) {
            response.setHeader("WWW-Authenticate", "Bearer");
            write(
                response,
                json,
                Problems.of(HttpStatus.UNAUTHORIZED, "sign-in-required", "Sign in first."));
          } else {
            write(response, json, Problems.notFound().getBody());
          }
        };
    AuthenticationEntryPoint keysAway =
        (request, response, outage) -> {
          LOG.atWarn()
              .addKeyValue("failure", outage.getClass().getSimpleName())
              .log("the signing keys cannot be loaded");
          write(
              response,
              json,
              Problems.of(
                  HttpStatus.SERVICE_UNAVAILABLE,
                  "sign-in-unavailable",
                  "The sign-in service does not answer. Try again in a moment."));
        };
    return http.authorizeHttpRequests(
            paths ->
                paths
                    .dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .requestMatchers("/actuator/health/**")
                    .permitAll()
                    .requestMatchers("/api/**")
                    .access(madeFor("cb-api"))
                    .requestMatchers("/internal/**")
                    .access(madeFor(Callers.FOR_SERVICES))
                    .anyRequest()
                    .denyAll())
        .oauth2ResourceServer(
            tokens ->
                tokens
                    .jwt(withDefaults())
                    .authenticationEntryPoint(signInFirst)
                    .withObjectPostProcessor(
                        new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                          @Override
                          public <F extends BearerTokenAuthenticationFilter> F postProcess(
                              F filter) {
                            filter.setAuthenticationFailureHandler(
                                (request, response, refused) ->
                                    (refused instanceof AuthenticationServiceException
                                            ? keysAway
                                            : signInFirst)
                                        .commence(request, response, refused));
                            return filter;
                          }
                        }))
        .exceptionHandling(
            refusals ->
                refusals
                    .authenticationEntryPoint(signInFirst)
                    .accessDeniedHandler(
                        (request, response, refused) -> {
                          if (refused instanceof CsrfException) {
                            signInFirst.commence(request, response, null);
                          } else {
                            write(response, json, refusal(audit.getObject(), request));
                          }
                        }))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .csrf(writes -> writes.csrfTokenRepository(new NoFormToken()))
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .build();
  }

  @Bean
  StrictHttpFirewall unknownMethodsGetTheirAnswerFromTheAddress() {
    StrictHttpFirewall firewall = new StrictHttpFirewall();
    firewall.setAllowedHttpMethods(METHODS);
    return firewall;
  }

  @Bean
  RequestRejectedHandler unusualRequests(JsonMapper json) {
    return (request, response, refused) -> {
      LOG.atInfo()
          .addKeyValue("failure", refused.getClass().getSimpleName())
          .log("a request was refused");
      write(
          response,
          json,
          Problems.of(HttpStatus.BAD_REQUEST, "request-invalid", "This request is not accepted."));
    };
  }

  private static AuthorizationManager<RequestAuthorizationContext> madeFor(String audience) {
    return (person, request) ->
        new AuthorizationDecision(
            person.get() instanceof JwtAuthenticationToken signedIn
                && signedIn.getToken().getAudience() != null
                && signedIn.getToken().getAudience().contains(audience));
  }

  private static ProblemDetail refusal(Audit audit, HttpServletRequest request) {
    Caller stranger =
        Callers.strangerWith(
            ((JwtAuthenticationToken) request.getUserPrincipal()).getToken(),
            request.getHeader(Callers.ADDRESS_HEADER));
    stranger.remember();
    try {
      TenantContext.run(
          stranger.scope(),
          () ->
              audit.denied(
                  AuditSubject.REQUEST,
                  null,
                  note -> note.with(AuditField.SUBJECT, stranger.name())));
      return Problems.of(HttpStatus.FORBIDDEN, "access-denied", "This is not open to you.");
    } catch (ErrorResponseException unavailable) {
      return unavailable.getBody();
    }
  }

  private static void write(HttpServletResponse response, JsonMapper json, ProblemDetail problem)
      throws IOException {
    response.setStatus(problem.getStatus());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    json.writeValue(response.getOutputStream(), problem);
  }
}
