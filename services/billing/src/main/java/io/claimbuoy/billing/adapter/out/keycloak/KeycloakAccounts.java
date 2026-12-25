package io.claimbuoy.billing.adapter.out.keycloak;

import io.claimbuoy.billing.application.Accounts;
import io.claimbuoy.platform.web.Problems;
import io.claimbuoy.platform.web.ServiceToken;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
class KeycloakAccounts implements Accounts {

  private record Role(String id, String name) {}

  private static final Logger LOG = LoggerFactory.getLogger(KeycloakAccounts.class);
  private static final String TENANT = "tenant_id";
  private static final String BEHIND = "sign-in-behind";
  private static final ParameterizedTypeReference<Map<String, Object>> ACCOUNT =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> ACCOUNTS =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Role>> ROLES =
      new ParameterizedTypeReference<>() {};

  private final RestClient http;

  KeycloakAccounts(
      RestClient.Builder clients,
      @Value("${claimbuoy.accounts.address}") String address,
      @Value("${claimbuoy.accounts.secret}") String secret,
      Clock clock) {
    ServiceToken token =
        new ServiceToken(
            clients, address + "/realms/claimbuoy", "claimbuoy-billing", secret, clock);
    this.http =
        clients
            .clone()
            .baseUrl(address + "/admin/realms/claimbuoy")
            .requestInterceptor(
                (request, body, next) -> {
                  request.getHeaders().setBearerAuth(token.get());
                  return next.execute(request, body);
                })
            .build();
  }

  @Override
  public UUID open(NewAccount account, Predicate<UUID> isKnown) {
    return answered(
        "sign-in-unavailable",
        "The sign-in service did not take the new account. Save again in a moment.",
        () -> {
          UUID subject;
          try {
            subject = create(account);
          } catch (HttpClientErrorException.BadRequest refused) {
            throw notAccepted(refused.getResponseBodyAsString());
          } catch (HttpClientErrorException.Conflict taken) {
            removeUnfinished(account, isKnown);
            subject = create(account);
          }
          try {
            give(subject, account.roles(), Set.of());
          } catch (RestClientException failure) {
            remove(subject);
            throw failure;
          }
          return subject;
        });
  }

  @Override
  public void changeRoles(UUID subject, Set<String> roles) {
    answered(
        BEHIND,
        "The roles are saved, but the sign-in service did not answer. Save once more to finish.",
        () -> {
          List<Role> held;
          try {
            held =
                http.get()
                    .uri("/users/{id}/role-mappings/realm", subject)
                    .retrieve()
                    .requiredBody(ROLES);
          } catch (HttpClientErrorException.NotFound gone) {
            throw Problems.refusal(
                HttpStatus.CONFLICT,
                "account-missing",
                "The sign-in service has no account for this person."
                    + " Deactivate this person and add them again under a new user name.");
          }
          give(subject, roles, Set.copyOf(held));
          signOut(subject);
          return subject;
        });
  }

  @Override
  public void close(UUID subject) {
    answered(
        BEHIND,
        "This person is locked out here, but the sign-in service did not answer."
            + " Deactivate once more to finish.",
        () -> {
          Map<String, Object> account;
          try {
            account = http.get().uri("/users/{id}", subject).retrieve().requiredBody(ACCOUNT);
          } catch (HttpClientErrorException.NotFound gone) {
            LOG.atWarn().addKeyValue("subject", subject).log("a closed account is not in Keycloak");
            return subject;
          }
          account.put("enabled", false);
          http.put()
              .uri("/users/{id}", subject)
              .contentType(MediaType.APPLICATION_JSON)
              .body(account)
              .retrieve()
              .toBodilessEntity();
          signOut(subject);
          return subject;
        });
  }

  @Override
  public void remove(UUID subject) {
    try {
      http.delete().uri("/users/{id}", subject).retrieve().toBodilessEntity();
    } catch (RestClientException failure) {
      LOG.atWarn()
          .addKeyValue("subject", subject)
          .addKeyValue("reason", reason(failure))
          .log("an unfinished account stays in Keycloak");
    }
  }

  private UUID create(NewAccount account) {
    URI place =
        http.post()
            .uri("/users")
            .contentType(MediaType.APPLICATION_JSON)
            .body(
                Map.of(
                    "username", account.username(),
                    "firstName", account.name(),
                    "email", account.email(),
                    "emailVerified", true,
                    "enabled", true,
                    "attributes", Map.of(TENANT, List.of(account.tenant().toString())),
                    "credentials",
                        List.of(
                            Map.of(
                                "type",
                                "password",
                                "value",
                                account.password(),
                                "temporary",
                                true))))
            .retrieve()
            .toBodilessEntity()
            .getHeaders()
            .getLocation();
    String path = place.getPath();
    return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
  }

  private void removeUnfinished(NewAccount account, Predicate<UUID> isKnown) {
    List<Map<String, Object>> found =
        http.get()
            .uri("/users?exact=true&username={username}", account.username())
            .retrieve()
            .requiredBody(ACCOUNTS);
    if (found.isEmpty()) {
      return;
    }
    UUID subject = UUID.fromString((String) found.getFirst().get("id"));
    boolean ours =
        found.getFirst().get("attributes") instanceof Map<?, ?> attributes
            && List.of(account.tenant().toString()).equals(attributes.get(TENANT));
    if (!ours || isKnown.test(subject)) {
      throw fault("username-taken", "#/username", "This user name is taken.");
    }
    remove(subject);
  }

  private void give(UUID subject, Set<String> wanted, Set<Role> held) {
    List<Role> all = http.get().uri("/roles").retrieve().requiredBody(ROLES);
    List<Role> missing =
        all.stream().filter(role -> wanted.contains(role.name()) && !held.contains(role)).toList();
    List<Role> tooMany = held.stream().filter(role -> !wanted.contains(role.name())).toList();
    mapRoles(HttpMethod.POST, subject, missing);
    mapRoles(HttpMethod.DELETE, subject, tooMany);
  }

  private void mapRoles(HttpMethod method, UUID subject, List<Role> roles) {
    if (!roles.isEmpty()) {
      http.method(method)
          .uri("/users/{id}/role-mappings/realm", subject)
          .contentType(MediaType.APPLICATION_JSON)
          .body(roles)
          .retrieve()
          .toBodilessEntity();
    }
  }

  private void signOut(UUID subject) {
    http.post().uri("/users/{id}/logout", subject).retrieve().toBodilessEntity();
  }

  private static RuntimeException notAccepted(String answer) {
    if (answer.contains("\"firstName\"")) {
      return fault("name-refused", "#/name", "Leave out the signs that names do not have.");
    }
    if (answer.contains("\"email\"")) {
      return fault("email-refused", "#/email", "Write an e-mail address.");
    }
    return fault(
        "password-refused", "#/password", "Choose a password that is not like the user name.");
  }

  private static RuntimeException fault(String code, String pointer, String detail) {
    return Problems.faults(code, detail, List.of(new Problems.Fault(pointer, detail)));
  }

  private static String reason(RestClientException failure) {
    return failure instanceof RestClientResponseException answer
        ? answer.getStatusCode().toString()
        : failure.getClass().getSimpleName();
  }

  private static <T> T answered(String code, String detail, Supplier<T> call) {
    try {
      return call.get();
    } catch (RestClientException failure) {
      LOG.atWarn().addKeyValue("reason", reason(failure)).log("Keycloak refused or did not answer");
      throw Problems.refusal(HttpStatus.SERVICE_UNAVAILABLE, code, detail);
    }
  }
}
