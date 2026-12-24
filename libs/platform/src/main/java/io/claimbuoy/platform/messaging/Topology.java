package io.claimbuoy.platform.messaging;

import java.time.Duration;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.QueueBuilder.Overflow;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

final class Topology {

  static final String WORK = "cb.work";
  static final String DEAD = "cb.dead";

  private static final int PARTITIONS = 6;
  private static final Duration DEAD_KEPT = Duration.ofDays(45);
  private static final Duration UNREAD_CHECK = Duration.ofSeconds(15);

  private Topology() {}

  static KafkaAdmin.NewTopics topics(Catalogue catalogue, String service, int replicas) {
    return new KafkaAdmin.NewTopics(
        catalogue.topics().stream()
            .filter(topic -> topic.owner().equals(service))
            .flatMap(topic -> declared(topic, replicas))
            .toArray(NewTopic[]::new));
  }

  private static Stream<NewTopic> declared(Catalogue.Topic topic, int replicas) {
    TopicBuilder facts = layout(topic.name(), topic, replicas);
    if (topic.isCompacted()) {
      facts.compact();
    } else {
      keep(facts, topic.kept());
    }
    return Stream.of(facts.build(), keep(layout(topic.dead(), topic, replicas), DEAD_KEPT).build());
  }

  private static TopicBuilder layout(String name, Catalogue.Topic topic, int replicas) {
    return TopicBuilder.name(name)
        .partitions(PARTITIONS)
        .replicas(replicas)
        .config(TopicConfig.MAX_MESSAGE_BYTES_CONFIG, String.valueOf(topic.largestBytes()));
  }

  private static TopicBuilder keep(TopicBuilder topic, Duration kept) {
    return topic.config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(kept.toMillis()));
  }

  static Declarables queues(Catalogue catalogue, String service) {
    TopicExchange work = new TopicExchange(WORK);
    TopicExchange dead = new TopicExchange(DEAD);
    return new Declarables(
        catalogue.queues().stream()
            .filter(queue -> queue.reader().equals(service))
            .flatMap(queue -> declared(queue, work, dead))
            .toArray(Declarable[]::new));
  }

  private static Stream<Declarable> declared(
      Catalogue.Queue queue, TopicExchange work, TopicExchange dead) {
    QueueBuilder jobs = QueueBuilder.durable(queue.name()).quorum();
    if (queue.retry() == null) {
      Queue unreliable = jobs.ttl(Math.toIntExact(UNREAD_CHECK.toMillis())).build();
      return Stream.of(unreliable, BindingBuilder.bind(unreliable).to(work).with(queue.name()));
    }
    Queue reliable =
        jobs.deliveryLimit(queue.retry().times())
            .deadLetterExchange(DEAD)
            .deadLetterRoutingKey(queue.dead())
            .withArgument("x-dead-letter-strategy", "at-least-once")
            .overflow(Overflow.rejectPublish)
            .withArgument("x-delayed-retry-type", "failed")
            .withArgument("x-delayed-retry-min", queue.retry().first().toMillis())
            .withArgument("x-delayed-retry-max", queue.retry().longest().toMillis())
            .build();
    Queue letters = QueueBuilder.durable(queue.dead()).quorum().deliveryLimit(-1).build();
    return Stream.of(
        reliable,
        BindingBuilder.bind(reliable).to(work).with(queue.name()),
        letters,
        BindingBuilder.bind(letters).to(dead).with(queue.dead()));
  }
}
