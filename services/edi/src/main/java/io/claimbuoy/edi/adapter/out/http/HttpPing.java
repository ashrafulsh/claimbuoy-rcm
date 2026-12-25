package io.claimbuoy.edi.adapter.out.http;

import io.claimbuoy.edi.application.PingLine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class HttpPing implements PingLine {

  private final RestClient client;

  HttpPing(RestClient.Builder builder, @Value("${claimbuoy.partner-address}") String address) {
    this.client = builder.baseUrl(address).build();
  }

  @Override
  public void ping() {
    client.get().uri("/sim/ping").retrieve().toBodilessEntity();
  }
}
