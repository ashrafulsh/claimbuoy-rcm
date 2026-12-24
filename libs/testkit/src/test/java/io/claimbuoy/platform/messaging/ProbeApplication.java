package io.claimbuoy.platform.messaging;

import io.claimbuoy.platform.audit.Deeds;
import io.claimbuoy.platform.messaging.Catalogue.Queue;
import io.claimbuoy.platform.messaging.Catalogue.Retry;
import io.claimbuoy.platform.messaging.Catalogue.Topic;
import io.claimbuoy.platform.reference.ReferenceConfiguration;
import io.claimbuoy.testkit.RoundTrips;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({ReferenceConfiguration.class, Deeds.class})
class ProbeApplication {

  static final String FACTS = "cb.probe.fact.v1";
  static final String LOST = "cb.probe.lost.v1";
  static final String CHECKS = "cb.platform.probe.v1";
  static final String WORK = "cb.probe.work";
  static final String ELSEWHERE = "cb.probe.elsewhere";
  static final String NOTED = "FactNoted";
  static final String REFERENCE = "cb.billing.reference.v1";

  private static final Set<String> SELF = Set.of("ledger");

  @Bean
  Catalogue probes() {
    return new Catalogue(
        List.of(
            topic(FACTS, NOTED),
            topic(LOST, NOTED),
            topic(CHECKS, NOTED),
            topic(REFERENCE, "TenantChanged", "PracticeChanged"),
            topic(Event.AUDIT, "AuditRecorded")),
        List.of(
            new Queue(
                WORK,
                "ledger",
                "ledger",
                new Retry(5, Duration.ofMillis(200), Duration.ofSeconds(2)),
                Set.of(NOTED)),
            new Queue(ELSEWHERE, "ledger", "edi", null, Set.of(NOTED))));
  }

  @Bean
  static RoundTrips roundTrips() {
    return new RoundTrips();
  }

  private static Topic topic(String name, String... types) {
    return new Topic(name, "ledger", SELF, SELF, Duration.ofDays(1), 1024 * 1024, Set.of(types));
  }

  @Bean
  EventReader facts(Effects effects) {
    return reader("facts", FACTS, effects);
  }

  @Bean
  EventReader checks(Effects effects) {
    return reader("checks", CHECKS, effects);
  }

  @Bean
  JobWorker jobs(Effects effects) {
    return new JobWorker() {
      @Override
      public String queue() {
        return WORK;
      }

      @Override
      public void handle(Event job) {
        effects.record(WORK, List.of(job));
      }
    };
  }

  private static EventReader reader(String name, String topic, Effects effects) {
    return new EventReader() {
      @Override
      public String name() {
        return name;
      }

      @Override
      public Set<String> topics() {
        return Set.of(topic);
      }

      @Override
      public void apply(List<Event> events) {
        effects.record(name, events);
      }
    };
  }
}
