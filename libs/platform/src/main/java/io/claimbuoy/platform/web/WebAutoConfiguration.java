package io.claimbuoy.platform.web;

import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.crypto.BlindIndex;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import org.springframework.format.FormatterRegistry;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;

@AutoConfiguration
@ConditionalOnWebApplication(type = Type.SERVLET)
@Import({Problems.class, EmptyValues.class})
class WebAutoConfiguration {

  @Bean
  Permissions permissions() {
    return Permissions.load();
  }

  @Bean
  Operations operations(@Value("${spring.application.name}") String service) {
    return Operations.of(service);
  }

  @Bean
  WebMvcRegistrations guardedCalls(
      @Value("${spring.application.name}") String service,
      Operations operations,
      Permissions permissions,
      ObjectProvider<GrantsSource> grants,
      ObjectProvider<Audit> audit,
      ObjectProvider<IdempotentCalls> calls,
      MeterRegistry metrics,
      Clock clock) {
    Callers callers = new Callers(service, permissions, grants, audit, metrics, clock);
    return new WebMvcRegistrations() {
      @Override
      public RequestMappingHandlerAdapter getRequestMappingHandlerAdapter() {
        return new GuardedHandlerAdapter(operations, callers, calls);
      }
    };
  }

  @Bean
  JsonMapperBuilderCustomizer textIsNoNumber() {
    return json ->
        json.withCoercionConfig(
            LogicalType.Textual,
            text ->
                text.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
  }

  @Bean
  JsonMapperBuilderCustomizer aDayIsNoNumber() {
    return json ->
        json.withCoercionConfig(
            LogicalType.DateTime,
            day -> day.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail));
  }

  @Bean
  WebMvcConfigurer anEmptyDayIsNoDay() {
    return new WebMvcConfigurer() {
      @Override
      public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(String.class, LocalDate.class, LocalDate::parse);
      }
    };
  }

  @Bean
  @ConditionalOnProperty("claimbuoy.grants.billing")
  GrantsSource remoteGrants(
      RestClient.Builder clients,
      @Value("${spring.application.name}") String service,
      @Value("${claimbuoy.grants.billing}") String billing,
      @Value("${claimbuoy.grants.realm}") String realm,
      @Value("${claimbuoy.grants.secret}") String secret,
      Clock clock) {
    return new RemoteGrants(
        clients.clone().baseUrl(billing).build(),
        new ServiceToken(clients, realm, "claimbuoy-" + service, secret, clock));
  }

  @Configuration(proxyBeanMethods = false)
  @ConditionalOnClass(JdbcClient.class)
  static class WithDatabase {

    @Bean
    @Lazy
    IdempotentCalls idempotentCalls(
        JdbcClient database,
        PlatformTransactionManager transactions,
        Clock clock,
        ObjectProvider<BlindIndex> index) {
      return new IdempotentCalls(database, transactions, clock, index::getObject);
    }
  }
}
