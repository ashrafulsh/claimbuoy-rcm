package io.claimbuoy.billing.adapter.out.edi;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.ServiceToken;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class ExchangeLine {

  private static final Duration CONNECT = Duration.ofSeconds(1);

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

  RestClient waitingAt(String path, Duration patience) {
    JdkClientHttpRequestFactory patient =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    patient.setReadTimeout(patience);
    return at(path).mutate().requestFactory(patient).build();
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
