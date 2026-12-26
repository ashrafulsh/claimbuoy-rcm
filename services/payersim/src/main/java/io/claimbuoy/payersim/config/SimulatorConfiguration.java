package io.claimbuoy.payersim.config;

import io.claimbuoy.payersim.application.AuthorizationDesk;
import io.claimbuoy.payersim.application.AuthorizationStore;
import io.claimbuoy.payersim.application.ClaimStore;
import io.claimbuoy.payersim.application.Mailbox;
import io.claimbuoy.payersim.application.PartnerDesk;
import io.claimbuoy.payersim.application.Silence;
import io.claimbuoy.payersim.application.Stage;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnableScheduling
@Configuration(proxyBeanMethods = false)
class SimulatorConfiguration {

  private static final String WANTED = "local";

  SimulatorConfiguration(@Value("${claimbuoy.simulator}") String allowed) {
    if (!WANTED.equals(allowed)) {
      throw new IllegalStateException(
          "the simulator has no sign-in and starts only with CB_SIMULATOR=local");
    }
  }

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  Silence silence(@Value("${claimbuoy.silence}") Duration length) {
    return new Silence(length);
  }

  @Bean
  AuthorizationDesk authorizationDesk(
      Mailbox mailbox,
      AuthorizationStore store,
      PlatformTransactionManager transactions,
      Clock clock,
      @Value("${claimbuoy.decide-after}") Duration decideAfter,
      Silence silence) {
    return new AuthorizationDesk(
        mailbox, store, new TransactionTemplate(transactions), clock, decideAfter, silence);
  }

  @Bean
  PartnerDesk partnerDesk(
      Mailbox mailbox,
      ClaimStore claims,
      PlatformTransactionManager transactions,
      Clock clock,
      @Value("${claimbuoy.answer-after}") Duration answerAfter,
      Silence silence,
      AuthorizationDesk authorizations) {
    return new PartnerDesk(
        mailbox,
        claims,
        new TransactionTemplate(transactions),
        clock,
        answerAfter,
        silence,
        authorizations);
  }

  @Bean
  Stage stage(
      Mailbox mailbox,
      AuthorizationStore authorizations,
      ClaimStore claims,
      PlatformTransactionManager transactions,
      Clock clock) {
    return new Stage(mailbox, authorizations, claims, new TransactionTemplate(transactions), clock);
  }

  @Bean
  Deliveries deliveries(Stage stage) {
    return new Deliveries(stage);
  }

  record Deliveries(Stage stage) {

    @Scheduled(fixedDelay = 1000)
    void everySecond() {
      stage.deliverDue();
    }
  }
}
