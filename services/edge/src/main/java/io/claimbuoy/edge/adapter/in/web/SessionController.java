package io.claimbuoy.edge.adapter.in.web;

import java.util.Map;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
class SessionController {

  private static final String TOKEN = "org.springframework.security.web.server.csrf.CsrfToken";

  @GetMapping("/auth/session")
  Mono<Map<String, String>> session(@RequestAttribute(TOKEN) Mono<CsrfToken> csrf) {
    return csrf.map(token -> Map.of("csrf", token.getToken()));
  }
}
