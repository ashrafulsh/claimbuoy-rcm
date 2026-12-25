package io.claimbuoy.platform.web;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

final class RemoteGrants implements GrantsSource {

  private static final Logger LOG = LoggerFactory.getLogger(RemoteGrants.class);

  private final RestClient billing;
  private final ServiceToken token;

  RemoteGrants(RestClient billing, ServiceToken token) {
    this.billing = billing;
    this.token = token;
  }

  @Override
  public Optional<Grants> of(UUID tenant, UUID subject) {
    try {
      return Optional.of(
          billing
              .get()
              .uri("/internal/v1/grants/{subject}", subject)
              .headers(headers -> headers.setBearerAuth(token.get()))
              .header("X-CB-Tenant", tenant.toString())
              .retrieve()
              .requiredBody(Grants.class));
    } catch (HttpClientErrorException.NotFound unknown) {
      return Optional.empty();
    } catch (RestClientException away) {
      LOG.warn("the grants of a person cannot be read", away);
      throw Problems.refusal(
          HttpStatus.SERVICE_UNAVAILABLE,
          "grants-unavailable",
          "Your rights cannot be checked now. Try again in a moment.");
    }
  }
}
