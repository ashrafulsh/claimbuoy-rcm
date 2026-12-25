package io.claimbuoy.platform.web;

import io.claimbuoy.platform.audit.Audit;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

@AutoConfiguration
@ConditionalOnWebApplication(type = Type.SERVLET)
@Import(Problems.class)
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

  @Configuration(proxyBeanMethods = false)
  @ConditionalOnClass(JdbcClient.class)
  static class WithDatabase {

    @Bean
    @Lazy
    IdempotentCalls idempotentCalls(
        JdbcClient database, PlatformTransactionManager transactions, Clock clock) {
      return new IdempotentCalls(database, transactions, clock);
    }
  }
}
