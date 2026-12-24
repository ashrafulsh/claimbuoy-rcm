package io.claimbuoy.platform.slice;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@Profile("slice")
public class SliceMessages {

  public static final String TOPIC = "cb.slice.check.v1";
  public static final String QUEUE = "cb.slice.ping";

  private static final long SEND_LIMIT_SECONDS = 5;

  private final KafkaTemplate<String, String> kafka;
  private final RabbitTemplate rabbit;
  private final JsonMapper json;

  SliceMessages(KafkaTemplate<String, String> kafka, RabbitTemplate rabbit, JsonMapper json) {
    this.kafka = kafka;
    this.rabbit = rabbit;
    this.json = json;
  }

  @Bean
  NewTopic sliceTopic() {
    return TopicBuilder.name(TOPIC).partitions(3).replicas(1).build();
  }

  @Bean
  Queue sliceQueue() {
    return QueueBuilder.durable(QUEUE).quorum().build();
  }

  public void publish(SliceEvent event) {
    try {
      kafka
          .send(TOPIC, event.checkId().toString(), json.writeValueAsString(event))
          .get(SEND_LIMIT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new KafkaException("stopped while sending", stopped);
    } catch (ExecutionException | TimeoutException outage) {
      throw new KafkaException("Kafka did not take the message", outage);
    }
  }

  public void askPartner(UUID checkId) {
    rabbit.convertAndSend(QUEUE, checkId.toString());
  }

  public SliceEvent read(String message) {
    return json.readValue(message, SliceEvent.class);
  }
}
