package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimAnswers.Status;
import io.claimbuoy.billing.application.ClaimStore.Task;
import io.claimbuoy.billing.domain.claim.StatusInquiry;
import io.claimbuoy.billing.domain.claim.StatusInquiry.Report;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StatusInquiryStore {

  record Question(
      StatusInquiry inquiry,
      UUID payer,
      String controlNumber,
      String payerClaimNumber,
      ClaimContent content) {}

  record Outcome(
      UUID id,
      Report report,
      List<Status> statuses,
      String payerClaimNumber,
      boolean isKnownToPayer,
      Task task,
      String taskReason) {
    public Outcome {
      statuses = List.copyOf(statuses);
    }
  }

  Optional<StatusInquiry> open(UUID claim, Instant now);

  Optional<StatusInquiry> alreadyOpen(UUID claim);

  Optional<StatusInquiry> find(UUID id);

  List<StatusInquiry> ofClaim(UUID claim, int most);

  Optional<Question> question(UUID id);

  Optional<StatusInquiry> queue(UUID id, Instant now);

  List<StatusInquiry> queueSilentOnes(
      Instant askedBefore, Instant queuedBefore, Instant now, int most);

  void giveUp(Instant askedBefore, Instant now);

  void answer(List<Outcome> outcomes, Instant now);
}
