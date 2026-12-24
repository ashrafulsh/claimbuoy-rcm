package io.claimbuoy.edge.adapter.in.web;

import java.net.URI;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

@Configuration(proxyBeanMethods = false)
@Profile("slice")
class WebPages {

  private static final URI START = URI.create("/system-check");

  @Bean
  RouterFunction<ServerResponse> pages() {
    return RouterFunctions.route()
        .GET("/", request -> ServerResponse.temporaryRedirect(START).build())
        .GET("/system-check", WebPages::application)
        .GET("/favicon.svg", WebPages::icon)
        .resources(
            "/assets/**",
            new ClassPathResource("static/assets/"),
            (asset, headers) ->
                headers.setCacheControl(
                    CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()))
        .build();
  }

  private static Mono<ServerResponse> application(ServerRequest request) {
    return file("static/index.html", MediaType.TEXT_HTML);
  }

  private static Mono<ServerResponse> icon(ServerRequest request) {
    return file("static/favicon.svg", MediaType.valueOf("image/svg+xml"));
  }

  private static Mono<ServerResponse> file(String path, MediaType type) {
    return ServerResponse.ok()
        .contentType(type)
        .cacheControl(CacheControl.noCache())
        .bodyValue(new ClassPathResource(path));
  }
}
