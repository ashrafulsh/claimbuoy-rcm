package io.claimbuoy.billing.adapter.out.edi;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.ServiceToken;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class ExchangeLine {

  private final RestClient.Builder clients;
  private final String address;
  private final ServiceToken token;

  ExchangeLine(
      RestClient.Builder clients,
      @Value("${claimbuoy.exchange}") String address,
      @Value("${claimbuoy.accounts.address}") String accounts,
      @Value("${claimbuoy.accounts.secret}") String secret,
      Clock clock) {
    this.clients = clients;
    this.address = address;
    this.token =
        new ServiceToken(
            clients, accounts + "/realms/claimbuoy", "claimbuoy-billing", secret, clock);
  }

  RestClient at(String path) {
    return clients
        .clone()
        .baseUrl(address + path)
        .requestInterceptor(
            (request, body, next) -> {
              request.getHeaders().setBearerAuth(token.get());
              request.getHeaders().set("X-CB-Tenant", TenantContext.require().tenant().toString());
              return next.execute(request, body);
            })
        .build();
  }
}
