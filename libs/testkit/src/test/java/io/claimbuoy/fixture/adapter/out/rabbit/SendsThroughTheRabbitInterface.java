package io.claimbuoy.fixture.adapter.out.rabbit;

import org.springframework.amqp.core.AmqpTemplate;

public class SendsThroughTheRabbitInterface {

  public void send(AmqpTemplate rabbit) {
    rabbit.convertAndSend("queue", "text");
  }
}
