package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimStore.Reject;
import io.claimbuoy.billing.application.ClaimStore.Task;
import io.claimbuoy.billing.application.ClaimStore.Try;
import io.claimbuoy.billing.domain.claim.ClaimState;
import io.claimbuoy.billing.domain.claim.Deadline;
import io.claimbuoy.billing.domain.claim.Standing;
import io.claimbuoy.billing.domain.claim.SubmissionState;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ClaimAnswerStore {

  record Held(
      Try sent,
      Standing standing,
      UUID encounter,
      UUID payer,
      String payerNumber,
      LocalDate sentOn,
      LocalDate today) {}

  record Outcome(
      UUID submission,
      UUID claim,
      SubmissionState answered,
      ClaimState to,
      String kind,
      Map<String, String> detail,
      Task task,
      String taskReason,
      Reject reject,
      boolean isRejectOver,
      String payerNumber,
      Deadline.Kind met,
      LocalDate metOn) {}

  List<UUID> submissions(UUID batch);

  void hold(Collection<UUID> submissions);

  List<Held> held(Collection<UUID> submissions, Instant now);

  void arrived(Collection<UUID> submissions);

  void apply(List<Outcome> outcomes, Instant now);

  void readable(UUID batch, Instant at);

  int batchesPassing(Map<UUID, Integer> justRejected, int smallest, int oneIn);
}
