package io.claimbuoy.platform.messaging;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

final class RabbitBroker implements Broker {

  static final String CHANNEL = "RABBIT";
  static final String TENANT = KafkaBroker.TENANT;

  private static final Logger LOG = LoggerFactory.getLogger(RabbitBroker.class);

  private final RabbitTemplate rabbit;
  private final AmqpAdmin admin;

  RabbitBroker(RabbitTemplate rabbit, AmqpAdmin admin) {
    this.rabbit = rabbit;
    this.admin = admin;
  }

  @Override
  public String channel() {
    return CHANNEL;
  }

  @Override
  public Answers send(List<Row> rows) {
    Answers answers = new Answers();
    Sends sends = new Sends(answers, failed -> null);
    try {
      rabbit.invoke(
          onOneChannel -> {
            for (Row row : rows) {
              sends.add(
                  row,
                  send(Topology.WORK, row.destination(), message(row))
                      .thenApply(RabbitBroker::taken));
            }
            return null;
          });
    } catch (AmqpException away) {
      LOG.warn("RabbitMQ takes no jobs", away);
    }
    sends.await();
    return answers;
  }

  private static String taken(String refused) {
    if (refused != null) {
      throw new AmqpException(refused);
    }
    return null;
  }

  CompletableFuture<String> send(String exchange, String queue, Message message) {
    CorrelationData receipt = new CorrelationData(message.getMessageProperties().getMessageId());
    rabbit.send(exchange, queue, message, receipt);
    return receipt
        .getFuture()
        .thenApply(
            confirm -> {
              if (receipt.getReturned() != null) {
                return "no queue takes it";
              }
              if (!confirm.ack()) {
                throw new AmqpException("not confirmed: " + confirm.reason());
              }
              return null;
            });
  }

  private static Message message(Row row) {
    return MessageBuilder.withBody(row.body().getBytes(UTF_8))
        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
        .setMessageId(row.id().toString())
        .setPriority(row.priority())
        .setHeader(TENANT, row.tenant().toString())
        .setHeaderIfAbsent(Traces.HEADER, row.traceparent())
        .build();
  }

  @Override
  public void repair() {
    try {
      admin.initialize();
    } catch (AmqpException away) {
      LOG.atWarn()
          .addKeyValue("failure", away.getClass().getSimpleName())
          .log("the queues cannot be checked");
    }
  }
}
