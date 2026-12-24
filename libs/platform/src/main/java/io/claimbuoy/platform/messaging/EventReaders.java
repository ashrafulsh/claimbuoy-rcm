package io.claimbuoy.platform.messaging;

import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.BatchAcknowledgingConsumerAwareMessageListener;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.util.backoff.FixedBackOff;

final class EventReaders implements SmartLifecycle {

  private static final Duration BETWEEN_POLLS = Duration.ofMillis(250);
  private static final Duration WITHOUT_A_RIGHT = Duration.ofSeconds(10);

  private final List<KafkaMessageListenerContainer<String, String>> containers;
  private final TaskScheduler scheduler;
  private final Clock clock;

  EventReaders(
      String service,
      List<EventReader> readers,
      Function<EventReader, PollListener> listeners,
      ConsumerFactory<String, String> kafka,
      TaskScheduler scheduler,
      Clock clock) {
    this.scheduler = scheduler;
    this.clock = clock;
    this.containers =
        readers.stream()
            .map(
                reader ->
                    container(nameOf(service, reader), reader, listeners.apply(reader), kafka))
            .toList();
  }

  static String nameOf(String service, EventReader reader) {
    return service + "." + reader.name();
  }

  private KafkaMessageListenerContainer<String, String> container(
      String name,
      EventReader reader,
      PollListener listener,
      ConsumerFactory<String, String> kafka) {
    ContainerProperties properties =
        new ContainerProperties(reader.topics().toArray(String[]::new));
    properties.setGroupId(name);
    properties.setAckMode(ContainerProperties.AckMode.MANUAL);
    properties.setPollTimeout(BETWEEN_POLLS.toMillis());
    properties.setMissingTopicsFatal(false);
    properties.setAuthExceptionRetryInterval(WITHOUT_A_RIGHT);
    properties.setConsumerRebalanceListener(
        new ConsumerAwareRebalanceListener() {
          @Override
          public void onPartitionsRevokedBeforeCommit(
              Consumer<?, ?> client, Collection<TopicPartition> partitions) {
            listener.forget(partitions);
          }
        });
    KafkaMessageListenerContainer<String, String> container =
        new KafkaMessageListenerContainer<>(kafka, properties);
    container.setBeanName(name);
    container.setCommonErrorHandler(
        new DefaultErrorHandler(new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS)));
    container.setupMessageListener(
        (BatchAcknowledgingConsumerAwareMessageListener<String, String>)
            (records, acknowledgment, client) ->
                listener.handle(
                    records,
                    client,
                    (partition, delay) -> {
                      container.pausePartition(partition);
                      scheduler.schedule(
                          () -> container.resumePartition(partition), clock.instant().plus(delay));
                    }));
    return container;
  }

  @Override
  public void start() {
    containers.forEach(KafkaMessageListenerContainer::start);
  }

  @Override
  public void stop() {
    containers.forEach(KafkaMessageListenerContainer::stop);
  }

  @Override
  public boolean isRunning() {
    return containers.stream().anyMatch(KafkaMessageListenerContainer::isRunning);
  }
}
