package io.claimbuoy.platform.web;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

public final class ServiceToken {

  private static final int ENDS_SOON_SECONDS = 20;

  private record Answer(String access_token, long expires_in) {}

  private record Held(String value, Instant end) {}

  private final RestClient signIn;
  private final String client;
  private final String secret;
  private final Clock clock;
  private volatile Held held = new Held("", Instant.EPOCH);

  public ServiceToken(
      RestClient.Builder clients, String realm, String client, String secret, Clock clock) {
    this.signIn = clients.clone().baseUrl(realm).build();
    this.client = client;
    this.secret = secret;
    this.clock = clock;
  }

  public String get() {
    Held known = held;
    if (clock.instant().isBefore(known.end())) {
      return known.value();
    }
    Answer fresh =
        signIn
            .post()
            .uri("/protocol/openid-connect/token")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(
                MultiValueMap.fromSingleValue(
                    Map.of(
                        "grant_type", "client_credentials",
                        "client_id", client,
                        "client_secret", secret)))
            .retrieve()
            .requiredBody(Answer.class);
    held =
        new Held(
            fresh.access_token(),
            clock.instant().plusSeconds(fresh.expires_in() - ENDS_SOON_SECONDS));
    return fresh.access_token();
  }
}
