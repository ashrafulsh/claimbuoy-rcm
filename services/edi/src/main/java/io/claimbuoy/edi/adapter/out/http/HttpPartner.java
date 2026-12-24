package io.claimbuoy.edi.adapter.out.http;

import io.claimbuoy.edi.application.Partner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
@Profile("slice")
class HttpPartner implements Partner {

  private final RestClient client;

  HttpPartner(RestClient.Builder builder, @Value("${claimbuoy.partner-address}") String address) {
    this.client = builder.baseUrl(address).build();
  }

  @Override
  public void ping() {
    client.get().uri("/sim/ping").retrieve().toBodilessEntity();
  }
}
