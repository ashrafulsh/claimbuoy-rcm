package io.claimbuoy.platform.reference;

import io.claimbuoy.platform.crypto.TenantKeys;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.api.Location;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration(proxyBeanMethods = false)
public class ReferenceConfiguration {

  @Bean
  FlywayConfigurationCustomizer referenceTables() {
    return tablesOf("db/reference");
  }

  static FlywayConfigurationCustomizer tablesOf(String folder) {
    return flyway -> {
      List<Location> places = new ArrayList<>(List.of(flyway.getLocations()));
      places.add(Location.fromPath("classpath:", folder));
      flyway.locations(places.toArray(Location[]::new));
    };
  }

  @Bean
  TenantRefs tenantRefs(JdbcClient database, TenantKeys keys) {
    return new TenantRefs(database, keys);
  }

  @Bean
  EventReader referenceReader(TenantRefs tenants, JdbcTemplate database) {
    return new ReferenceReader(tenants, database);
  }

  @Bean
  TenantWalk tenantWalk(TenantRefs tenants, MeterRegistry metrics) {
    return new TenantWalk(tenants, metrics);
  }
}
