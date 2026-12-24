package io.claimbuoy.edge.adapter.out.keycloak;

import io.claimbuoy.edge.config.EdgeSettings;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class SignInService {

  private static final Logger LOG = LoggerFactory.getLogger(SignInService.class);
  private static final Duration PATIENCE = Duration.ofSeconds(3);

  private final WebClient http = WebClient.create();
  private final EdgeSettings settings;

  SignInService(EdgeSettings settings) {
    this.settings = settings;
  }

  public Mono<Boolean> isAwake() {
    return http.get()
        .uri(settings.signInPath("certs"))
        .retrieve()
        .toBodilessEntity()
        .timeout(PATIENCE)
        .thenReturn(true)
        .onErrorResume(
            outage -> {
              LOG.atWarn()
                  .addKeyValue("failure", outage.getClass().getSimpleName())
                  .log("the sign-in service does not answer");
              return Mono.just(false);
            });
  }

  public Mono<Void> signOut(String refreshToken) {
    return http.post()
        .uri(settings.signInPath("logout"))
        .body(
            BodyInserters.fromFormData(
                MultiValueMap.fromSingleValue(
                    Map.of(
                        "client_id",
                        EdgeSettings.CLIENT,
                        "client_secret",
                        settings.secret(),
                        "refresh_token",
                        refreshToken))))
        .retrieve()
        .toBodilessEntity()
        .timeout(PATIENCE)
        .then()
        .onErrorResume(
            outage -> {
              LOG.atWarn()
                  .addKeyValue("failure", outage.getClass().getSimpleName())
                  .log("the login stays open in Keycloak until it ends");
              return Mono.empty();
            });
  }
}
