package io.claimbuoy.edi.adapter.out.billing;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import io.claimbuoy.platform.web.ServiceToken;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

@Component
class BillingClient {

  private final RestClient billing;
  private final ServiceToken token;

  BillingClient(
      RestClient.Builder clients,
      @Value("${claimbuoy.grants.billing}") String address,
      @Value("${claimbuoy.grants.realm}") String realm,
      @Value("${claimbuoy.grants.secret}") String secret,
      Clock clock) {
    this.billing = clients.clone().baseUrl(address).build();
    this.token = new ServiceToken(clients, realm, "claimbuoy-edi", secret, clock);
  }

  <T> T get(String path, UUID id, Class<T> type) {
    try {
      return billing.get().uri(path, id).headers(this::sign).retrieve().requiredBody(type);
    } catch (HttpClientErrorException.NotFound unknown) {
      throw Problems.notFound();
    }
  }

  <T> T post(String path, Object body, Class<T> type) {
    return billing
        .post()
        .uri(path)
        .headers(this::sign)
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .retrieve()
        .requiredBody(type);
  }

  private void sign(HttpHeaders headers) {
    headers.setBearerAuth(token.get());
    headers.set("X-CB-Tenant", TenantContext.require().tenant().toString());
  }
}
