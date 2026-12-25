package io.claimbuoy.platform.reference;

import io.claimbuoy.platform.messaging.EventReader;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
@Import(ReferenceConfiguration.class)
public class PayerReferenceConfiguration {

  @Bean
  FlywayConfigurationCustomizer payerTables() {
    return ReferenceConfiguration.tablesOf("db/payers");
  }

  @Bean
  EventReader payerReader(JdbcTemplate database) {
    return new PayerReader(database);
  }
}
