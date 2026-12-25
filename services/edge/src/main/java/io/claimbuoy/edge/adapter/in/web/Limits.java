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

  private static final long LARGEST_BODY = 1024 * 1024;
  private static final long LARGEST_CODE_LIST = 200 * LARGEST_BODY;
  private static final Pattern CODE_LIST =
      Pattern.compile("/api/billing/v1/code-sets/[0-9a-f-]{36}/file");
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
    boolean codeList = CODE_LIST.matcher(request.getPath().value()).matches();
    if (length > (codeList ? LARGEST_CODE_LIST : LARGEST_BODY)) {
      throw Problems.refusal(
          HttpStatus.CONTENT_TOO_LARGE,
          "body-too-large",
          codeList
              ? "A code list has at most 200 megabytes."
              : "Send at most one megabyte at a time.");
    }
    if (length < 0
        && WITH_BODY.contains(request.getMethod())
        && request.getHeaders().containsHeader("Transfer-Encoding")) {
      throw Problems.refusal(
          HttpStatus.LENGTH_REQUIRED, "length-missing", "Say how long the body is.");
    }
  }
}
