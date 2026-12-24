package io.claimbuoy.billing.config;

import io.claimbuoy.billing.application.Accounts;
import io.claimbuoy.billing.application.GrantsCache;
import io.claimbuoy.billing.application.People;
import io.claimbuoy.billing.application.PersonStore;
import io.claimbuoy.billing.application.PracticeStore;
import io.claimbuoy.billing.application.Practices;
import io.claimbuoy.billing.application.TenantStore;
import io.claimbuoy.billing.application.Tenants;
import io.claimbuoy.billing.application.Workplaces;
import io.claimbuoy.platform.tenancy.TenantSwitch;
import io.claimbuoy.platform.web.Permissions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class BillingConfiguration {

  @Bean
  Practices practices(PracticeStore store) {
    return new Practices(store);
  }

  @Bean
  Workplaces workplaces(TenantStore tenants, PracticeStore practices) {
    return new Workplaces(tenants, practices);
  }

  @Bean
  People people(
      PersonStore store,
      PracticeStore practices,
      Accounts accounts,
      GrantsCache grants,
      Permissions permissions,
      PlatformTransactionManager transactions) {
    return new People(
        store, practices, accounts, grants, permissions, new TransactionTemplate(transactions));
  }

  @Bean
  Tenants tenants(TenantStore store, People people, TenantSwitch tenants) {
    return new Tenants(store, people, tenants);
  }
}
