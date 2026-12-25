package io.claimbuoy.platform.crypto;

import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.messaging.Outbox;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;

@AutoConfiguration(afterName = "io.claimbuoy.platform.messaging.MessagingAutoConfiguration")
@ConditionalOnBean(Outbox.class)
class CryptoAutoConfiguration {

  private static final Logger LOG = LoggerFactory.getLogger(CryptoAutoConfiguration.class);
  private static final Duration AFTER_THE_START = Duration.ofMinutes(5);
  private static final Duration LOOKED_FOR = Duration.ofHours(1);

  @Bean
  MasterKeyFile masterKeyFile(
      @Value("${spring.application.name}") String service, Environment secrets) {
    String file = "master_key_" + service;
    MasterKeyFile key = new MasterKeyFile(file, secrets.getProperty(file, ""));
    if (!key.isThere()) {
      LOG.error("the service does not become ready: {}", key.wanted());
    }
    return key;
  }

  @Bean
  HealthIndicator masterKey(MasterKeyFile file) {
    return () ->
        file.isThere()
            ? Health.up().build()
            : Health.outOfService().withDetail("wanted", file.wanted()).build();
  }

  @Bean
  TenantKeys tenantKeys(
      @Value("${spring.application.name}") String service,
      JdbcTemplate database,
      PlatformTransactionManager transactions,
      MasterKeyFile master,
      Clock clock) {
    return new TenantKeys(service, database, transactions, master, clock);
  }

  @Bean
  FieldCipher fieldCipher(@Value("${spring.application.name}") String service, TenantKeys keys) {
    return new FieldCipher(
        service,
        () -> keys.active(KeyPurpose.FIELD),
        version -> keys.of(KeyPurpose.FIELD, version));
  }

  @Bean
  FileCipher fileCipher(@Value("${spring.application.name}") String service, TenantKeys keys) {
    return new FileCipher(
        service, () -> keys.active(KeyPurpose.FILE), version -> keys.of(KeyPurpose.FILE, version));
  }

  @Bean
  BlindIndex blindIndex(TenantKeys keys) {
    return new BlindIndex(() -> keys.active(KeyPurpose.BLIND));
  }

  @Bean
  KeyRotation keyRotation(
      JdbcTemplate database,
      PlatformTransactionManager transactions,
      TenantKeys keys,
      FieldCipher cipher,
      ObjectProvider<SealedColumn> columns,
      Audit audit,
      Clock clock,
      MeterRegistry metrics,
      @Value("${spring.application.name}") String service) {
    KeyRotation rotation =
        new KeyRotation(
            database, transactions, keys, cipher, columns.orderedStream().toList(), audit, clock);
    UnreadableValue.counted();
    Gauge.builder("cb.key.rows.pending", rotation, KeyRotation::pending)
        .tag("service", service)
        .tag("purpose", KeyPurpose.FIELD.column())
        .register(metrics);
    return rotation;
  }

  @Bean
  ApplicationRunner keyRotationSchedule(
      KeyRotation rotation,
      ObjectProvider<TenantWalk> tenants,
      @Qualifier("messagingScheduler") TaskScheduler scheduler,
      Clock clock) {
    return arguments ->
        tenants.ifAvailable(
            walk -> {
              Runnable round = walk.each("key-rotation", rotation::work);
              scheduler.scheduleWithFixedDelay(
                  () -> {
                    if (!walk.active().isEmpty()) {
                      round.run();
                    }
                  },
                  clock.instant().plus(AFTER_THE_START),
                  LOOKED_FOR);
            });
  }
}
