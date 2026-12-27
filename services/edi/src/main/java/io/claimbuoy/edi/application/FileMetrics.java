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
  private final Clock clock;
  private final Map<UUID, Instant> contacts = new ConcurrentHashMap<>();
  private final Map<UUID, Long> quarantined = new ConcurrentHashMap<>();
  private final Map<UUID, Long> remittances = new ConcurrentHashMap<>();
  private final Map<UUID, Long> unknown = new ConcurrentHashMap<>();

  public FileMetrics(MeterRegistry metrics, Clock clock) {
    this.metrics = metrics;
    this.clock = clock;
    metrics.gauge(
        "cb.edi.poll.age.seconds",
        contacts,
        known ->
            known.values().stream()
                .mapToLong(since -> Duration.between(since, clock.instant()).toSeconds())
                .max()
                .orElse(0));
    metrics.gauge("cb.edi.file.quarantined", quarantined, FileMetrics::sum);
    metrics.gauge("cb.remit.held.open", remittances, FileMetrics::sum);
    metrics.gauge("cb.batch.unknown.open", unknown, FileMetrics::sum);
  }

  private static double sum(Map<UUID, Long> known) {
    return known.values().stream().mapToLong(Long::longValue).sum();
  }

  void answered(String kind, Instant batchLeftAt) {
    metrics
        .timer("cb.ack.delay", "kind", kind)
        .record(Duration.between(batchLeftAt, clock.instant()));
  }

  void unknown(UUID tenant, long batches) {
    unknown.put(tenant, batches);
  }

  void arrivedLate() {
    metrics.counter("cb.batch.arrived.late").increment();
  }

  void count(String direction, String state) {
    metrics.counter("cb.edi.file", "direction", direction, "state", state).increment();
  }

  void released(long claims, long held) {
    metrics.counter("cb.remit.claims", "result", "ready").increment(claims - held);
    metrics.counter("cb.remit.claims", "result", "held").increment(held);
  }

  public void readRemittance(Runnable reading) {
    metrics.timer("cb.remit.read").record(reading);
  }

  void measured(
      UUID tenant, Instant oldestContact, long heldForAnHour, long remittancesHeldForADay) {
    contacts.put(tenant, oldestContact);
    quarantined.put(tenant, heldForAnHour);
    remittances.put(tenant, remittancesHeldForADay);
  }
}
