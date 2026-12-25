package io.claimbuoy.platform.audit;

import io.claimbuoy.platform.messaging.Outbox;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;

@AutoConfiguration(afterName = "io.claimbuoy.platform.messaging.MessagingAutoConfiguration")
@ConditionalOnBean(Outbox.class)
class AuditAutoConfiguration {

  private static final Duration AFTER_THE_ANCHOR = Duration.ofMinutes(7);
  private static final Duration LOOKED_FOR = Duration.ofHours(1);

  @Bean
  AuditTrail auditTrail(
      JdbcTemplate database,
      PlatformTransactionManager transactions,
      Outbox outbox,
      Tracer tracer,
      Clock clock,
      @Value("${spring.application.name}") String service) {
    return new AuditTrail(database, transactions, outbox, tracer, clock, service);
  }

  @Bean
  Audit audit(AuditTrail trail, EntityManager entities) {
    return new Audit(trail, entities::flush);
  }

  @Bean
  AuditVerifier auditVerifier(JdbcTemplate database) {
    return new AuditVerifier(database);
  }

  @Bean
  Anchors anchors(@Value("${claimbuoy.audit.anchors}") String folder) {
    return new Anchors(folder);
  }

  @Bean
  ApplicationRunner auditWatch(
      @Value("${spring.application.name}") String service,
      AuditVerifier verifier,
      Anchors anchors,
      ObjectProvider<TenantWalk> tenants,
      PlatformTransactionManager transactions,
      @Qualifier("messagingScheduler") TaskScheduler scheduler,
      Clock clock,
      MeterRegistry metrics) {
    AuditWatch watch =
        new AuditWatch(
            service,
            verifier,
            anchors,
            () -> {
              TenantWalk walk = tenants.getIfAvailable();
              return walk == null ? List.of() : walk.active();
            },
            transactions,
            clock,
            metrics);
    return arguments ->
        scheduler.scheduleWithFixedDelay(
            watch::look, clock.instant().plus(AFTER_THE_ANCHOR), LOOKED_FOR);
  }

  @Bean
  @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
  static DefaultPointcutAdvisor auditedMethods(ObjectProvider<Audit> audit) {
    MethodInterceptor advice =
        call -> {
          Audit.Running running =
              new Audit.Running(
                  AnnotationUtils.findAnnotation(call.getMethod(), Audited.class).value());
          Object answer =
              ScopedValue.where(Audit.RUNNING, running).<Object, Throwable>call(call::proceed);
          audit.getObject().finish(running);
          return answer;
        };
    DefaultPointcutAdvisor advisor =
        new DefaultPointcutAdvisor(new AnnotationMatchingPointcut(null, Audited.class), advice);
    advisor.setOrder(Ordered.HIGHEST_PRECEDENCE);
    return advisor;
  }
}
