package io.claimbuoy.edge.adapter.in.web;

import io.lettuce.core.RedisException;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponse;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

@Component
@Order(-2)
class Problems implements WebExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(Problems.class);
  private static final String CODE = "urn:claimbuoy:problem:";
  private static final String SESSION_ENDED_MEANWHILE = "Session was invalidated";
  private static final Map<String, String> REASONS =
      Map.of(
          "sign-in-unavailable", "unavailable",
          "sessions-unavailable", "sessions",
          "too-many-requests", "limited");

  private final JsonMapper json;

  Problems(JsonMapper json) {
    this.json = json;
  }

  static ErrorResponseException signInFirst() {
    return refusal(HttpStatus.UNAUTHORIZED, "sign-in-required", "Sign in first.");
  }

  static ErrorResponseException signInUnavailable() {
    return refusal(
        HttpStatus.SERVICE_UNAVAILABLE,
        "sign-in-unavailable",
        "The sign-in service does not answer. Try again in a moment.");
  }

  static ErrorResponseException tooManyRequests(Duration pause) {
    ErrorResponseException refused =
        refusal(
            HttpStatus.TOO_MANY_REQUESTS,
            "too-many-requests",
            "That was too much in a short time. Wait a moment.");
    refused.getHeaders().set(HttpHeaders.RETRY_AFTER, String.valueOf(pause.toSeconds()));
    return refused;
  }

  static ErrorResponseException refusal(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(URI.create(CODE + code));
    return new ErrorResponseException(status, problem, null);
  }

  @Override
  public Mono<Void> handle(ServerWebExchange exchange, Throwable failure) {
    ServerHttpResponse response = exchange.getResponse();
    if (response.isCommitted()) {
      return Mono.error(failure);
    }
    ErrorResponse answer = answer(failure);
    String path = exchange.getRequest().getPath().value();
    if (path.equals(BrowserSecurity.LOGIN) || path.equals(BrowserSecurity.CALLBACK)) {
      String code = answer.getBody().getType().toString().replace(CODE, "");
      response.setStatusCode(HttpStatus.FOUND);
      response
          .getHeaders()
          .setLocation(URI.create("/signin?reason=" + REASONS.getOrDefault(code, "failed")));
      return response.setComplete();
    }
    response.setStatusCode(answer.getStatusCode());
    response.getHeaders().putAll(answer.getHeaders());
    response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
    return response.writeWith(
        Mono.fromSupplier(
            () -> response.bufferFactory().wrap(json.writeValueAsBytes(answer.getBody()))));
  }

  private static ErrorResponse answer(Throwable failure) {
    return switch (failure) {
      case ErrorResponse known
          when !known.getStatusCode().isSameCodeAs(HttpStatus.GATEWAY_TIMEOUT) ->
          known;
      case ErrorResponse timeout -> serviceUnavailable(failure);
      case IOException outage -> serviceUnavailable(outage);
      case AuthenticationServiceException outage -> {
        LOG.atWarn()
            .addKeyValue("failure", outage.getClass().getSimpleName())
            .log("the sign-in service does not answer");
        yield signInUnavailable();
      }
      case DataAccessException outage -> sessionsUnavailable(outage);
      case RedisException outage -> sessionsUnavailable(outage);
      case IllegalStateException ended when SESSION_ENDED_MEANWHILE.equals(ended.getMessage()) ->
          signInFirst();
      default -> {
        LOG.error("a request ended with an error nobody expected", failure);
        yield refusal(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "internal-error",
            "Something went wrong here. Try again, and tell us if it stays.");
      }
    };
  }

  private static ErrorResponse sessionsUnavailable(RuntimeException outage) {
    LOG.atWarn()
        .addKeyValue("failure", outage.getClass().getSimpleName())
        .log("the sessions cannot be read");
    return refusal(
        HttpStatus.SERVICE_UNAVAILABLE,
        "sessions-unavailable",
        "ClaimBuoy cannot check who you are right now. Try again in a moment.");
  }

  private static ErrorResponse serviceUnavailable(Throwable outage) {
    LOG.atWarn()
        .addKeyValue("failure", outage.getClass().getSimpleName())
        .log("a service behind the edge does not answer");
    return refusal(
        HttpStatus.SERVICE_UNAVAILABLE,
        "service-unavailable",
        "This part of ClaimBuoy does not answer. Try again in a moment.");
  }
}
