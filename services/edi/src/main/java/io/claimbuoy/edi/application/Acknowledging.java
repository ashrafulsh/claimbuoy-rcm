package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.AnswerStore.BatchAnswer;
import io.claimbuoy.edi.application.AnswerStore.Matched;
import io.claimbuoy.edi.application.OutboundEvents.Acknowledged;
import io.claimbuoy.edi.application.OutboundEvents.Verdict;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.edi.domain.Reading.ClaimAnswer;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Gatherers;

public class Acknowledging {

  private static final int CHUNK = 500;
  private static final String ENVELOPE = "TA1";
  private static final Set<String> ACCEPTED = Set.of("A", "E");
  private static final Set<String> REFUSED = Set.of("R", "M", "W", "X");

  private final AnswerStore store;
  private final OutboundEvents events;
  private final FileMetrics metrics;

  public Acknowledging(AnswerStore store, OutboundEvents events, FileMetrics metrics) {
    this.store = store;
    this.events = events;
    this.metrics = metrics;
  }

  void tell(UUID file, Reading reading) {
    if (!reading.answers().isEmpty()) {
      tellOfBatches(store.aboutBatches(file));
    }
    Map<UUID, Instant> batches = new HashMap<>();
    for (List<ClaimAnswer> claims :
        reading.claims().stream().gather(Gatherers.windowFixed(CHUNK)).toList()) {
      List<Matched> matched = store.keep(file, claims);
      Map<String, ClaimAnswer> byNumber =
          claims.stream().collect(Collectors.toMap(ClaimAnswer::pcn, Function.identity()));
      events.acknowledged(
          matched.stream().map(one -> new Acknowledged(one, byNumber.get(one.pcn()))).toList());
      matched.stream()
          .filter(one -> one.batchLeftAt() != null)
          .forEach(one -> batches.put(one.batch(), one.batchLeftAt()));
    }
    batches.values().forEach(leftAt -> metrics.answered("277CA", leftAt));
  }

  private void tellOfBatches(List<BatchAnswer> answers) {
    events.answered(
        answers.stream().map(Acknowledging::verdict).flatMap(Optional::stream).toList());
    answers.stream()
        .filter(one -> one.batchLeftAt() != null)
        .forEach(one -> metrics.answered(one.kind(), one.batchLeftAt()));
  }

  private static Optional<Verdict> verdict(BatchAnswer answer) {
    boolean isEnvelope = answer.kind().equals(ENVELOPE);
    if (REFUSED.contains(answer.code())) {
      return Optional.of(new Verdict(answer, isEnvelope ? "ENVELOPE" : "SYNTAX"));
    }
    return !isEnvelope && ACCEPTED.contains(answer.code())
        ? Optional.of(new Verdict(answer, null))
        : Optional.empty();
  }
}
