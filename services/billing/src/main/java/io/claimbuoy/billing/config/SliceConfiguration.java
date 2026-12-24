package io.claimbuoy.billing.config;

import io.claimbuoy.billing.application.CheckAnnouncer;
import io.claimbuoy.billing.application.CheckedTiers;
import io.claimbuoy.billing.application.SystemCheckStore;
import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.platform.slice.SliceMessages;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.core.task.VirtualThreadTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@Profile("slice")
@Import(SliceMessages.class)
class SliceConfiguration {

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
