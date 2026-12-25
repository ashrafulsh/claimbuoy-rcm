package io.claimbuoy.platform.messaging;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.listener.DirectMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener;
import org.springframework.context.SmartLifecycle;

final class JobWorkers implements SmartLifecycle {

  static final String REASON = "x-cb-reason";

  private static final Logger LOG = LoggerFactory.getLogger(JobWorkers.class);
  private static final int PREFETCH = 1;
  private static final int PATIENCE_SECONDS = 8;
  private static final Duration DURING_AN_OUTAGE = Duration.ofSeconds(1);

  private final Work work;
  private final Catalogue catalogue;
  private final RabbitBroker broker;
  private final Traces traces;
  private final List<DirectMessageListenerContainer> containers;

  JobWorkers(
      List<JobWorker> workers,
      Work work,
      Catalogue catalogue,
      RabbitBroker broker,
      ConnectionFactory rabbit,
      Traces traces) {
    this.work = work;
    this.catalogue = catalogue;
    this.broker = broker;
    this.traces = traces;
    this.containers = workers.stream().map(worker -> container(worker, rabbit)).toList();
  }

  private DirectMessageListenerContainer container(JobWorker worker, ConnectionFactory rabbit) {
    Catalogue.Queue queue = catalogue.queue(worker.queue());
    DirectMessageListenerContainer container = new DirectMessageListenerContainer(rabbit);
    container.setQueueNames(queue.name());
    container.setConsumersPerQueue(worker.atOnce());
    container.setPrefetchCount(PREFETCH);
    container.setAcknowledgeMode(AcknowledgeMode.MANUAL);
    container.setMissingQueuesFatal(false);
    container.setMessageListener(
        (ChannelAwareMessageListener)
            (message, channel) -> handle(worker, queue, message, channel));
    container.afterPropertiesSet();
    return container;
  }

  private void handle(JobWorker worker, Catalogue.Queue queue, Message message, Channel channel)
      throws IOException {
    long tag = message.getMessageProperties().getDeliveryTag();
    try {
      workOn(worker, queue, message);
      channel.basicAck(tag, false);
    } catch (MessageRefused refused) {
      LOG.atError()
          .addKeyValue("queue", queue.name())
          .addKeyValue("reason", refused.getMessage())
          .log("a job is refused");
      if (queue.retry() == null) {
        channel.basicReject(tag, false);
      } else if (isKept(queue, message, refused)) {
        channel.basicAck(tag, false);
      } else {
        channel.basicReject(tag, true);
      }
    } catch (RuntimeException failure) {
      LOG.atWarn().setCause(failure).addKeyValue("queue", queue.name()).log("a job failed");
      channel.basicReject(tag, queue.retry() != null);
    }
  }

  private void workOn(JobWorker worker, Catalogue.Queue queue, Message message) {
    Object trace = message.getMessageProperties().getHeader(Traces.HEADER);
    while (true) {
      try {
        traces.handling(
            queue.name(),
            queue.name(),
            trace instanceof String text ? List.of(text) : List.of(),
            () -> work.handle(worker, job(queue, message)));
        return;
      } catch (RuntimeException failure) {
        if (!isRunning() || !work.isOutage(failure)) {
          throw failure;
        }
        LOG.atWarn().addKeyValue("queue", queue.name()).log("the worker waits for the database");
        rest(failure);
      }
    }
  }

  private static void rest(RuntimeException failure) {
    try {
      Thread.sleep(DURING_AN_OUTAGE);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw failure;
    }
  }

  private static Event job(Catalogue.Queue queue, Message message) {
    Event job = Event.read(new String(message.getBody(), UTF_8));
    Object tenant = message.getMessageProperties().getHeader(RabbitBroker.TENANT);
    if (tenant == null || !tenant.toString().equals(job.tenantId().toString())) {
      throw new MessageRefused("The header x-cb-tenant is missing or names another tenant.");
    }
    job.requireKnown(queue.name(), queue.types());
    return job;
  }

  private boolean isKept(Catalogue.Queue queue, Message message, MessageRefused refused) {
    message.getMessageProperties().setHeader(REASON, refused.getMessage());
    message.getMessageProperties().setExpiration(null);
    try {
      return broker
              .send(Topology.DEAD, queue.dead(), message)
              .get(PATIENCE_SECONDS, TimeUnit.SECONDS)
          == null;
    } catch (ExecutionException | TimeoutException | AmqpException away) {
      LOG.atWarn()
          .setCause(away)
          .addKeyValue("queue", queue.name())
          .log("a dead job cannot be kept now");
      return false;
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  @Override
  public void start() {
    containers.forEach(DirectMessageListenerContainer::start);
  }

  @Override
  public void stop() {
    containers.forEach(DirectMessageListenerContainer::stop);
  }

  @Override
  public boolean isRunning() {
    return containers.stream().anyMatch(DirectMessageListenerContainer::isRunning);
  }
}
