package io.claimbuoy.edge.adapter.in.web;

import java.time.Duration;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
class Limits {

  private static final long MEGABYTE = 1024 * 1024;
  private static final Pattern LIST =
      Pattern.compile("/api/billing/v1/(code-sets|fee-schedules)/[0-9a-f-]{36}/file");
  private static final String EXCHANGED_FILE = "/api/edi/v1/files";
  private static final Set<HttpMethod> WITH_BODY =
      Set.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH);

  private final RedisRateLimiter limiter;

  Limits(RedisRateLimiter limiter) {
    this.limiter = limiter;
  }

  Mono<Void> countLogin(ServerWebExchange exchange) {
    return count("login", addressOf(exchange), Duration.ofSeconds(6));
  }

  static String addressOf(ServerWebExchange exchange) {
    return exchange.getRequest().getRemoteAddress().getAddress().getHostAddress();
  }

  Mono<Void> countRequest(ServerWebExchange exchange, WebFilterChain chain) {
    checkSize(exchange.getRequest());
    return exchange
        .getPrincipal()
        .flatMap(person -> count("person", person.getName(), Duration.ofSeconds(1)))
        .then(chain.filter(exchange));
  }

  private Mono<Void> count(String limit, String who, Duration pause) {
    return limiter
        .isAllowed(limit, who)
        .filter(RedisRateLimiter.Response::isAllowed)
        .switchIfEmpty(Mono.error(() -> Problems.tooManyRequests(pause)))
        .then();
  }

  private static void checkSize(ServerHttpRequest request) {
    long length = request.getHeaders().getContentLength();
    int most = megabytes(request.getPath().value());
    if (length > most * MEGABYTE) {
      throw Problems.refusal(
          HttpStatus.CONTENT_TOO_LARGE,
          "body-too-large",
          most == 1
              ? "Send at most one megabyte at a time."
              : "A file has at most " + most + " megabytes.");
    }
    if (length < 0
        && WITH_BODY.contains(request.getMethod())
        && request.getHeaders().containsHeader("Transfer-Encoding")) {
      throw Problems.refusal(
          HttpStatus.LENGTH_REQUIRED, "length-missing", "Say how long the body is.");
    }
  }

  private static int megabytes(String path) {
    if (LIST.matcher(path).matches()) {
      return 200;
    }
    return EXCHANGED_FILE.equals(path) ? 50 : 1;
  }
}
