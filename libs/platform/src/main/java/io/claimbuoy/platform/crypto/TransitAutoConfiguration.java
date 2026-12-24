package io.claimbuoy.platform.crypto;

import static java.util.stream.Collectors.toMap;

import io.claimbuoy.platform.web.ServiceToken;
import java.security.PublicKey;
import java.time.Clock;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.client.RestClient;

@AutoConfiguration(after = CryptoAutoConfiguration.class)
class TransitAutoConfiguration {

  @Configuration(proxyBeanMethods = false)
  @ConditionalOnProperty("claimbuoy.transit.readers.claimbuoy-insight")
  static class Owner {

    @Bean
    TransitDesk transitDesk(TenantKeys keys, Environment settings) {
      Map<String, PublicKey> readers =
          Binder.get(settings)
              .bind("claimbuoy.transit.readers", Bindable.mapOf(String.class, String.class))
              .get()
              .entrySet()
              .stream()
              .collect(
                  toMap(
                      Map.Entry::getKey,
                      reader ->
                          KeyWrap.publicKey(
                              reader.getKey().replace("claimbuoy-", "transit_public_key_"),
                              reader.getValue())));
      return new TransitDesk(keys, readers);
    }

    @Bean
    SealedPayload sealedPayload(TenantKeys keys) {
      return new SealedPayload(
          () -> keys.active(KeyPurpose.TRANSIT), version -> keys.of(KeyPurpose.TRANSIT, version));
    }
  }

  @Configuration(proxyBeanMethods = false)
  @ConditionalOnProperty("claimbuoy.transit.private-key")
  static class Reader {

    @Bean
    SealedPayload sealedPayload(
        RestClient.Builder clients,
        @Value("${spring.application.name}") String service,
        @Value("${claimbuoy.transit.private-key}") String privateKey,
        @Value("${claimbuoy.transit.billing}") String billing,
        @Value("${claimbuoy.transit.realm}") String realm,
        @Value("${claimbuoy.transit.secret}") String secret,
        Clock clock) {
      TransitKeys keys =
          new TransitKeys(
              clients.clone().baseUrl(billing).build(),
              new ServiceToken(clients, realm, "claimbuoy-" + service, secret, clock),
              KeyWrap.privateKey("transit_private_key_" + service, privateKey),
              clock);
      return new SealedPayload(
          () -> {
            throw new IllegalStateException("only billing seals a payload");
          },
          keys::of);
    }
  }
}
