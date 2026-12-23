package io.claimbuoy.fixture.adapter.out.kafka;

import org.springframework.kafka.core.KafkaTemplate;

public record SendsToKafka(KafkaTemplate<String, String> kafka) {}
