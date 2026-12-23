package io.claimbuoy.fixture.adapter.out.rabbit;

import org.springframework.amqp.rabbit.core.RabbitTemplate;

public record SendsToRabbit(RabbitTemplate rabbit) {}
