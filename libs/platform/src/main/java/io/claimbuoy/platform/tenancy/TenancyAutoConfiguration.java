package io.claimbuoy.platform.tenancy;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

@AutoConfiguration(
    beforeName = "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration")
@ConditionalOnClass(HibernateJpaVendorAdapter.class)
class TenancyAutoConfiguration {

  @Bean
  HibernateJpaVendorAdapter jpaVendorAdapter() {
    TenantJpaDialect dialect = new TenantJpaDialect();
    return new HibernateJpaVendorAdapter() {
      @Override
      public HibernateJpaDialect getJpaDialect() {
        return dialect;
      }
    };
  }

  @Bean
  TransactionManagerCustomizer<JpaTransactionManager> stepsMayBeTakenBack() {
    return transactions -> transactions.setNestedTransactionAllowed(true);
  }

  @Bean
  TenantSwitch tenantSwitch(JdbcClient database) {
    return new TenantSwitch(database);
  }

  @Bean
  TenantTables tenantTables(
      JdbcClient database, @Value("${spring.application.name}") String service) {
    return new TenantTables(database, service);
  }

  @Bean
  SmartInitializingSingleton everyTableHasATenant(TenantTables tables) {
    return tables::check;
  }
}
