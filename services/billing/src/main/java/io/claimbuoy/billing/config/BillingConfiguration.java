package io.claimbuoy.billing.config;

import io.claimbuoy.billing.application.Accounts;
import io.claimbuoy.billing.application.CheckAnnouncer;
import io.claimbuoy.billing.application.CheckedTiers;
import io.claimbuoy.billing.application.GrantsCache;
import io.claimbuoy.billing.application.People;
import io.claimbuoy.billing.application.PersonStore;
import io.claimbuoy.billing.application.PracticeStore;
import io.claimbuoy.billing.application.Practices;
import io.claimbuoy.billing.application.ReferenceEvents;
import io.claimbuoy.billing.application.SystemCheckStore;
import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.billing.application.TenantStore;
import io.claimbuoy.billing.application.Tenants;
import io.claimbuoy.billing.application.Workplaces;
import io.claimbuoy.platform.tenancy.TenantSwitch;
import io.claimbuoy.platform.web.Permissions;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.VirtualThreadTaskExecutor;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class BillingConfiguration {

  @Bean
  Practices practices(PracticeStore store, ReferenceEvents events) {
    return new Practices(store, events);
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
  Tenants tenants(TenantStore store, People people, TenantSwitch tenants, ReferenceEvents events) {
    return new Tenants(store, people, tenants, events);
  }

  @Bean
  CheckedTiers checkedTiers(@Value("${claimbuoy.search}") boolean search) {
    return CheckedTiers.withSearch(search);
  }

  @Bean
  SystemChecks systemChecks(
      SystemCheckStore store,
      CheckAnnouncer announcer,
      CheckedTiers tiers,
      Clock clock,
      PlatformTransactionManager transactions) {
    return new SystemChecks(
        store,
        announcer,
        tiers,
        clock,
        new VirtualThreadTaskExecutor("system-check-"),
        new TransactionTemplate(transactions));
  }
}
