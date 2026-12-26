package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.Reading.ClaimAnswer;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AnswerStore {

  record BatchAnswer(
      UUID batch,
      UUID practice,
      String kind,
      String code,
      List<String> issues,
      Instant batchLeftAt) {}

  record Matched(
      String pcn, UUID claim, UUID submission, UUID batch, UUID practice, Instant batchLeftAt) {}

  List<BatchAnswer> aboutBatches(UUID file);

  List<Matched> keep(UUID file, List<ClaimAnswer> claims);
}
