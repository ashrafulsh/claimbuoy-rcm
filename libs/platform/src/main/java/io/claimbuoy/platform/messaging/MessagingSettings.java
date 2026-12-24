package io.claimbuoy.platform.messaging;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("claimbuoy.messaging")
record MessagingSettings(
    @DefaultValue({"1s", "5s", "25s"}) List<Duration> retries,
    @DefaultValue("1") int replicas,
    String relayPassword) {}
