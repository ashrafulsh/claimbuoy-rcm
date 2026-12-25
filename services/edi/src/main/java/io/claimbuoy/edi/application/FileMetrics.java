package io.claimbuoy.edi.application;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class FileMetrics {

  private final MeterRegistry metrics;
  private final Map<UUID, Instant> contacts = new ConcurrentHashMap<>();
  private final Map<UUID, Long> quarantined = new ConcurrentHashMap<>();

  public FileMetrics(MeterRegistry metrics, Clock clock) {
    this.metrics = metrics;
    metrics.gauge(
        "cb.edi.poll.age.seconds",
        contacts,
        known ->
            known.values().stream()
                .mapToLong(since -> Duration.between(since, clock.instant()).toSeconds())
                .max()
                .orElse(0));
    metrics.gauge(
        "cb.edi.file.quarantined",
        quarantined,
        known -> known.values().stream().mapToLong(Long::longValue).sum());
  }

  void count(String direction, String state) {
    metrics.counter("cb.edi.file", "direction", direction, "state", state).increment();
  }

  void measured(UUID tenant, Instant oldestContact, long heldForAnHour) {
    contacts.put(tenant, oldestContact);
    quarantined.put(tenant, heldForAnHour);
  }
}
