package io.claimbuoy.edge.adapter.in.web;

import static org.springframework.web.reactive.function.server.RequestPredicates.path;

import java.time.Duration;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.RequestPredicate;
import org.springframework.web.reactive.function.server.RequestPredicates;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

@Configuration(proxyBeanMethods = false)
class WebPages {

  private static final MediaType ICON = MediaType.valueOf("image/svg+xml");
  private static final RequestPredicate FOR_PROGRAMS =
      path("/api/**")
          .or(path("/auth/**"))
          .or(path("/logout/**"))
          .or(path("/assets/**"))
          .or(path("/actuator/**"));

  private static final RequestPredicate KNOWN_PAGES =
      Stream.of(
              "/",
              "/signin",
              "/no-access",
              "/system-check",
              "/admin/users",
              "/admin/users/{id}",
              "/admin/practices",
              "/admin/practices/{id}")
          .map(RequestPredicates::path)
          .reduce(RequestPredicate::or)
          .orElseThrow();

  @Bean
  RouterFunction<ServerResponse> pages() {
    return RouterFunctions.route()
        .GET(KNOWN_PAGES, request -> page(HttpStatus.OK))
        .GET("/favicon.svg", request -> file(HttpStatus.OK, "static/favicon.svg", ICON))
        .resources(
            "/assets/**",
            new ClassPathResource("static/assets/"),
            (asset, headers) ->
                headers.setCacheControl(
                    CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()))
        .GET("/**", FOR_PROGRAMS.negate(), request -> page(HttpStatus.NOT_FOUND))
        .build();
  }

  private static Mono<ServerResponse> page(HttpStatus status) {
    return file(status, "static/index.html", MediaType.TEXT_HTML);
  }

  private static Mono<ServerResponse> file(HttpStatus status, String path, MediaType type) {
    return ServerResponse.status(status)
        .contentType(type)
        .cacheControl(CacheControl.noCache())
        .bodyValue(new ClassPathResource(path));
  }
}
