package io.claimbuoy.testkit;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

public final class KeycloakAdmin {

  private static final ParameterizedTypeReference<Map<String, Object>> OBJECT =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST =
      new ParameterizedTypeReference<>() {};

  private final String address;
  private final RestClient http;

  public KeycloakAdmin() {
    address = LocalService.IDENTITY.settingsFor("admin").get("KEYCLOAK_ADDRESS");
    Map<String, Object> login =
        RestClient.create(address)
            .post()
            .uri("/realms/master/protocol/openid-connect/token")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(
                MultiValueMap.fromSingleValue(
                    Map.of(
                        "grant_type", "password",
                        "client_id", "admin-cli",
                        "username", "admin",
                        "password", LocalService.identityPassword())))
            .retrieve()
            .body(OBJECT);
    http =
        RestClient.builder()
            .baseUrl(address + "/admin/realms/claimbuoy")
            .defaultHeaders(headers -> headers.setBearerAuth((String) login.get("access_token")))
            .build();
  }

  public int statusOfAPasswordLogin(String username, String password) {
    return RestClient.create(address)
        .post()
        .uri("/realms/claimbuoy/protocol/openid-connect/token")
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .body(
            MultiValueMap.fromSingleValue(
                Map.of(
                    "grant_type",
                    "password",
                    "client_id",
                    "admin-cli",
                    "username",
                    username,
                    "password",
                    password)))
        .exchange((request, answer) -> answer.getStatusCode().value());
  }

  public boolean knows(String username) {
    return !found(username).isEmpty();
  }

  public Map<String, Object> account(String username) {
    return found(username).getFirst();
  }

  public List<String> roles(String username) {
    return http
        .get()
        .uri("/users/{id}/role-mappings/realm", account(username).get("id"))
        .retrieve()
        .body(LIST)
        .stream()
        .map(role -> (String) role.get("name"))
        .toList();
  }

  public void create(Map<String, Object> account) {
    http.post()
        .uri("/users")
        .contentType(MediaType.APPLICATION_JSON)
        .body(account)
        .retrieve()
        .toBodilessEntity();
  }

  public void give(String username, String... roles) {
    List<Map<String, Object>> given =
        http.get().uri("/roles").retrieve().body(LIST).stream()
            .filter(role -> List.of(roles).contains(role.get("name")))
            .toList();
    http.post()
        .uri("/users/{id}/role-mappings/realm", account(username).get("id"))
        .contentType(MediaType.APPLICATION_JSON)
        .body(given)
        .retrieve()
        .toBodilessEntity();
  }

  public void signOut(String username) {
    http.post()
        .uri("/users/{id}/logout", account(username).get("id"))
        .retrieve()
        .toBodilessEntity();
  }

  public void tokensLast(Duration time) {
    http.put()
        .uri("")
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("accessTokenLifespan", time.toSeconds()))
        .retrieve()
        .toBodilessEntity();
  }

  public long signedOutTimes(String username) {
    String path = "users/" + account(username).get("id") + "/logout";
    return http.get()
        .uri("/admin-events?resourcePath={path}&max=100", path)
        .retrieve()
        .body(LIST)
        .size();
  }

  private List<Map<String, Object>> found(String username) {
    return http.get().uri("/users?exact=true&username={username}", username).retrieve().body(LIST);
  }
}
