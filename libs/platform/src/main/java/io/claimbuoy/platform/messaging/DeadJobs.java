package io.claimbuoy.platform.messaging;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.GetResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpIOException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageBuilderSupport;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.RabbitUtils;

final class DeadJobs {

  private static final int MOST = 200;
  private static final int PATIENCE_SECONDS = 8;
  private static final int LOOKS = 4;
  private static final Duration BETWEEN_LOOKS = Duration.ofMillis(300);

  private interface Reading<T> {
    T of(Channel channel, List<GetResponse> letters) throws IOException;
  }

  private final ConnectionFactory rabbit;
  private final RabbitBroker broker;

  DeadJobs(ConnectionFactory rabbit, RabbitBroker broker) {
    this.rabbit = rabbit;
    this.broker = broker;
  }

  List<DeadLetter> of(Catalogue.Queue queue) {
    return reading(
        queue, (channel, letters) -> letters.stream().map(letter -> shown(queue, letter)).toList());
  }

  Optional<String> replay(Catalogue.Queue queue, String id, Consumer<String> before) {
    return take(queue, id, true, before);
  }

  Optional<String> discard(Catalogue.Queue queue, String id, Consumer<String> before) {
    return take(queue, id, false, before);
  }

  private Optional<String> take(
      Catalogue.Queue queue, String id, boolean again, Consumer<String> before) {
    Optional<String> tenant = tenantOfTaken(queue, id, again, before);
    for (int look = 1; look < LOOKS && tenant.isEmpty(); look++) {
      LockSupport.parkNanos(BETWEEN_LOOKS.toNanos());
      tenant = tenantOfTaken(queue, id, again, before);
    }
    return tenant;
  }

  private Optional<String> tenantOfTaken(
      Catalogue.Queue queue, String id, boolean again, Consumer<String> before) {
    return reading(
        queue,
        (channel, letters) -> {
          for (GetResponse letter : letters) {
            if (id.equals(letter.getProps().getMessageId())) {
              String tenant = String.valueOf(headers(letter).get(RabbitBroker.TENANT));
              before.accept(tenant);
              if (again) {
                sendAgain(queue, letter);
              }
              channel.basicAck(letter.getEnvelope().getDeliveryTag(), false);
              letters.remove(letter);
              return Optional.of(tenant);
            }
          }
          return Optional.empty();
        });
  }

  private void sendAgain(Catalogue.Queue queue, GetResponse letter) {
    MessageBuilderSupport<Message> job =
        MessageBuilder.withBody(letter.getBody())
            .setContentType(MessageProperties.CONTENT_TYPE_JSON)
            .setMessageId(letter.getProps().getMessageId());
    for (String name : List.of(RabbitBroker.TENANT, Traces.HEADER)) {
      Object value = headers(letter).get(name);
      if (value != null) {
        job.setHeader(name, value.toString());
      }
    }
    try {
      String refused =
          broker
              .send(Topology.WORK, queue.name(), job.build())
              .get(PATIENCE_SECONDS, TimeUnit.SECONDS);
      if (refused != null) {
        throw new AmqpException(refused);
      }
    } catch (ExecutionException | TimeoutException away) {
      throw new AmqpException("the job was not taken back", away);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new AmqpException("stopped while sending a job again", stopped);
    }
  }

  private synchronized <T> T reading(Catalogue.Queue queue, Reading<T> reading) {
    Connection connection = rabbit.createConnection();
    try (Channel channel = connection.createChannel(false)) {
      RabbitUtils.setPhysicalCloseRequired(channel, true);
      List<GetResponse> letters = new ArrayList<>();
      GetResponse next = channel.basicGet(queue.dead(), false);
      while (next != null) {
        letters.add(next);
        next = letters.size() < MOST ? channel.basicGet(queue.dead(), false) : null;
      }
      T answer = reading.of(channel, letters);
      for (GetResponse letter : letters) {
        channel.basicReject(letter.getEnvelope().getDeliveryTag(), true);
      }
      channel.queueDeclarePassive(queue.dead());
      return answer;
    } catch (IOException away) {
      throw new AmqpIOException(away);
    } catch (TimeoutException away) {
      throw new AmqpException("the dead jobs cannot be read", away);
    }
  }

  private static DeadLetter shown(Catalogue.Queue queue, GetResponse letter) {
    Map<String, Object> headers = headers(letter);
    Object reason = headers.get(JobWorkers.REASON);
    String id = letter.getProps().getMessageId();
    Event job = null;
    try {
      job = Event.read(new String(letter.getBody(), UTF_8));
    } catch (MessageRefused unreadable) {
      reason = unreadable.getMessage();
    }
    return new DeadLetter(
        "job:" + queue.name() + ":" + id,
        DeadLetter.JOB,
        queue.name(),
        queue.reader(),
        job != null && queue.types().contains(job.eventType()) ? job.eventType() : null,
        job == null ? null : job.eventId(),
        job == null ? null : job.tenantId(),
        headers.get("x-death") instanceof List<?> deaths
                && !deaths.isEmpty()
                && deaths.getFirst() instanceof Map<?, ?> last
                && last.get("time") instanceof Date time
            ? time.toInstant()
            : null,
        reason == null ? queue.retry().times() + 1 : 1,
        reason == null ? "The worker failed each time." : reason.toString(),
        DeadLetter.OPEN);
  }

  private static Map<String, Object> headers(GetResponse letter) {
    Map<String, Object> headers = letter.getProps().getHeaders();
    return headers == null ? Map.of() : headers;
  }
}
