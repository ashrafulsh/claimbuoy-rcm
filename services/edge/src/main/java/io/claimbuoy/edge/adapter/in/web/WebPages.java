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
              "/admin/practices",
              "/admin/practices/{id}",
              "/admin/users",
              "/admin/users/{id}",
              "/approvals",
              "/claims",
              "/claims/batches/{id}",
              "/claims/{id}",
              "/edi/files",
              "/edi/files/{id}",
              "/eligibility",
              "/eligibility/load",
              "/encounters",
              "/encounters/load",
              "/encounters/{id}",
              "/ledger/entries",
              "/ledger/entries/{id}",
              "/ledger/periods",
              "/no-access",
              "/patients",
              "/patients/{id}",
              "/patients/{id}/coverages/new",
              "/patients/{id}/coverages/{coverageId}",
              "/patients/{id}/encounters/new",
              "/patients/{id}/prior-auths/new",
              "/platform/dead-letters",
              "/posting/deposits",
              "/posting/deposits/load",
              "/posting/deposits/new",
              "/posting/exceptions",
              "/posting/exceptions/{id}",
              "/posting/provider-level",
              "/posting/tasks",
              "/prior-auths",
              "/prior-auths/{id}",
              "/remits",
              "/remits/{id}",
              "/scrub",
              "/setup/adjustment-roles",
              "/setup/adjustment-roles/new",
              "/setup/codes",
              "/setup/codes/{id}",
              "/setup/contracts",
              "/setup/contracts/{id}",
              "/setup/contracts/{id}/try",
              "/setup/fee-schedules",
              "/setup/fee-schedules/{id}",
              "/setup/partners",
              "/setup/partners/{id}",
              "/setup/payers",
              "/setup/payers/{id}",
              "/setup/payers/{id}/rules/new",
              "/setup/payers/{id}/rules/{ruleId}",
              "/setup/providers",
              "/setup/providers/{id}",
              "/setup/rules",
              "/setup/rules/{id}",
              "/setup/rules/{id}/new",
              "/setup/rules/{id}/{code}",
              "/signin",
              "/system-check")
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
