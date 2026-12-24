package io.claimbuoy.edge.config;

import java.net.URL;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.security.jackson.SecurityJacksonModules;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.server.WebSessionServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.session.MapSession;
import org.springframework.session.config.ReactiveSessionRepositoryCustomizer;
import org.springframework.session.data.redis.ReactiveRedisSessionRepository;
import org.springframework.session.data.redis.RedisSessionMapper;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EdgeSettings.class)
class SignInConfiguration {

  private static final Logger LOG = LoggerFactory.getLogger(SignInConfiguration.class);

  @Bean
  ReactiveClientRegistrationRepository keycloakClient(EdgeSettings settings) {
    return new InMemoryReactiveClientRegistrationRepository(
        ClientRegistration.withRegistrationId(EdgeSettings.PROVIDER)
            .clientId(EdgeSettings.CLIENT)
            .clientSecret(settings.secret())
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri(settings.address() + "/auth/callback")
            .scope("openid", "profile")
            .issuerUri(settings.issuer().toString())
            .authorizationUri(settings.issuer() + "/protocol/openid-connect/auth")
            .tokenUri(settings.signInPath("token"))
            .jwkSetUri(settings.signInPath("certs"))
            .userNameAttributeName("sub")
            .build());
  }

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  ServerOAuth2AuthorizedClientRepository tokensStayInTheSession() {
    return new WebSessionServerOAuth2AuthorizedClientRepository();
  }

  @Bean
  RedisSerializer<Object> springSessionDefaultRedisSerializer() {
    var json =
        new GenericJacksonJsonRedisSerializer(
            JsonMapper.builder()
                .addModules(
                    SecurityJacksonModules.getModules(
                        getClass().getClassLoader(),
                        BasicPolymorphicTypeValidator.builder().allowIfSubType(URL.class)))
                .build());
    return new RedisSerializer<>() {
      @Override
      public byte[] serialize(Object value) {
        return json.serialize(value);
      }

      @Override
      public Object deserialize(byte[] stored) {
        try {
          return json.deserialize(stored);
        } catch (SerializationException unreadable) {
          LOG.warn("a part of a session cannot be read and is left out", unreadable);
          return null;
        }
      }
    };
  }

  @Bean
  ReactiveSessionRepositoryCustomizer<ReactiveRedisSessionRepository> brokenSessionsEnd() {
    RedisSessionMapper mapper = new RedisSessionMapper();
    return sessions ->
        sessions.setRedisSessionMapper(
            (id, stored) ->
                Mono.<MapSession>fromSupplier(() -> mapper.apply(id, stored))
                    .onErrorResume(IllegalStateException.class, broken -> Mono.empty()));
  }
}
