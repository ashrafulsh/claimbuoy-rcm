package io.claimbuoy.platform.messaging;

import static java.util.stream.Collectors.toMap;

import io.claimbuoy.platform.audit.Audit;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.admin.Admin;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(
    afterName = {
      "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration",
      "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
      "org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration",
      "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration"
    },
    beforeName = "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration")
@ConditionalOnBean(JdbcConnectionDetails.class)
@EnableConfigurationProperties(MessagingSettings.class)
class MessagingAutoConfiguration {

  private static final Duration MEASURED = Duration.ofSeconds(15);
  private static final Duration TIDIED = Duration.ofHours(1);

  @Bean
  ProducerListener<Object, Object> kafkaProducerListener() {
    LoggingProducerListener<Object, Object> log = new LoggingProducerListener<>();
    log.setIncludeContents(false);
    return log;
  }

  @Bean
  @ConditionalOnMissingBean
  Catalogue messageCatalogue() {
    return Catalogue.load();
  }

  @Bean
  Traces messageTraces(Tracer tracer, Propagator propagator) {
    return new Traces(tracer, propagator);
  }

  @Bean
  Outbox outbox(
      JdbcTemplate database,
      Catalogue catalogue,
      @Value("${spring.application.name}") String service,
      Traces traces,
      Clock clock) {
    return new Outbox(database, catalogue, service, traces, clock);
  }

  @Bean
  Leases leases(JdbcClient database, Clock clock) {
    return new Leases(database, clock);
  }

  @Bean
  Inbox inbox(JdbcClient database, Clock clock) {
    return new Inbox(database, clock);
  }

  @Bean
  Work messageWork(
      Inbox inbox,
      JdbcClient database,
      PlatformTransactionManager transactions,
      MeterRegistry metrics) {
    return new Work(
        inbox,
        database,
        new TransactionTemplate(transactions),
        metrics.counter("cb.inbox.duplicate"));
  }

  @Bean
  KafkaBroker kafkaBroker(
      KafkaTemplate<String, String> kafka, KafkaAdmin admin, Catalogue catalogue) {
    return new KafkaBroker(kafka, admin, catalogue);
  }

  @Bean
  RabbitBroker rabbitBroker(RabbitTemplate rabbit, AmqpAdmin admin) {
    return new RabbitBroker(rabbit, admin);
  }

  @Bean
  RelayDatabase relayDatabase(
      JdbcConnectionDetails database,
      @Value("${spring.application.name}") String service,
      MessagingSettings settings) {
    return RelayDatabase.of(database.getJdbcUrl(), service, settings.relayPassword());
  }

  @Bean
  Relays relays(Relay.Connections connections, List<Broker> brokers) {
    return new Relays(brokers.stream().map(broker -> new Relay(connections, broker)).toList());
  }

  @Bean
  KafkaAdmin.NewTopics eventTopics(
      Catalogue catalogue,
      @Value("${spring.application.name}") String service,
      MessagingSettings settings) {
    return Topology.topics(catalogue, service, settings.replicas());
  }

  @Bean
  Declarables jobQueues(Catalogue catalogue, @Value("${spring.application.name}") String service) {
    return Topology.queues(catalogue, service);
  }

  @Bean
  DeadTopics deadTopics(
      KafkaTemplate<String, String> kafka, ConsumerFactory<String, String> consumers) {
    return new DeadTopics(kafka, consumers);
  }

  @Bean(defaultCandidate = false)
  ThreadPoolTaskScheduler messagingScheduler() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setThreadNamePrefix("messaging-");
    scheduler.setDaemon(true);
    scheduler.setPoolSize(4);
    return scheduler;
  }

  @Bean
  EventReaders eventReaders(
      @Value("${spring.application.name}") String service,
      ObjectProvider<EventReader> readers,
      Work work,
      DeadTopics dead,
      Catalogue catalogue,
      MessagingSettings settings,
      ConsumerFactory<String, String> kafka,
      @Qualifier("messagingScheduler") TaskScheduler scheduler,
      Traces traces,
      Clock clock) {
    return new EventReaders(
        service,
        readers.orderedStream().toList(),
        reader ->
            new PollListener(
                EventReaders.nameOf(service, reader),
                reader,
                work,
                dead,
                catalogue,
                settings.retries(),
                traces),
        kafka,
        scheduler,
        clock);
  }

  @Bean
  DeadLetters deadLetters(
      RelayDatabase database,
      Catalogue catalogue,
      @Value("${spring.application.name}") String service,
      ConnectionFactory rabbit,
      RabbitBroker broker,
      Replays replays,
      Inbox inbox,
      Work work,
      Audit audit) {
    return new DeadLetters(
        database.client(),
        database.transaction(),
        catalogue,
        service,
        new DeadJobs(rabbit, broker),
        replays,
        inbox,
        work,
        audit);
  }

  @Bean
  DeadLettersController deadLettersController(DeadLetters letters) {
    return new DeadLettersController(letters);
  }

  @Bean
  Replays replays(
      @Value("${spring.application.name}") String service,
      ObjectProvider<EventReader> readers,
      Work work,
      Inbox inbox,
      DeadTopics dead,
      Catalogue catalogue) {
    return new Replays(
        readers.stream()
            .collect(toMap(reader -> EventReaders.nameOf(service, reader), reader -> reader)),
        work,
        inbox,
        dead,
        catalogue);
  }

  @Bean
  JobWorkers jobWorkers(
      ObjectProvider<JobWorker> workers,
      Work work,
      Catalogue catalogue,
      RabbitBroker broker,
      ConnectionFactory rabbit,
      Traces traces) {
    return new JobWorkers(
        workers.orderedStream().toList(), work, catalogue, broker, rabbit, traces);
  }

  @Bean
  Housekeeping messageHousekeeping(RelayDatabase database, Clock clock) {
    return new Housekeeping(database.client(), clock);
  }

  @Bean
  Telemetry messageTelemetry(
      @Value("${spring.application.name}") String service,
      MeterRegistry metrics,
      RelayDatabase database,
      Clock clock,
      AmqpAdmin rabbit,
      DeadLetters letters,
      ObjectProvider<EventReader> readers,
      KafkaAdmin kafka) {
    return new Telemetry(
        service,
        metrics,
        database.client(),
        clock,
        rabbit,
        letters.workQueues(),
        readers.stream()
            .collect(toMap(reader -> EventReaders.nameOf(service, reader), EventReader::topics)),
        () -> Admin.create(kafka.getConfigurationProperties()));
  }

  @Bean
  ApplicationRunner messagingUpkeep(
      Telemetry telemetry,
      Housekeeping housekeeping,
      @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return arguments -> {
      scheduler.scheduleWithFixedDelay(telemetry::measure, MEASURED);
      scheduler.scheduleWithFixedDelay(housekeeping::tidy, TIDIED);
    };
  }
}
