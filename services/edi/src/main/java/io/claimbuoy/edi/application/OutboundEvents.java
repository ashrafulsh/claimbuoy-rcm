package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.AnswerStore.BatchAnswer;
import io.claimbuoy.edi.application.AnswerStore.Matched;
import io.claimbuoy.edi.domain.OutboundBatch;
import io.claimbuoy.edi.domain.Reading.ClaimAnswer;
import java.util.List;
import java.util.UUID;

public interface OutboundEvents {

  record LeftOut(UUID submissionId, String field, String code) {}

  record Verdict(BatchAnswer answer, String rejectedAt) {}

  record Acknowledged(Matched claim, ClaimAnswer answer) {}

  void sent(OutboundBatch batch);

  void held(OutboundBatch batch, OutboundBatch.State state, String code);

  void leftOut(OutboundBatch batch, List<LeftOut> claims);

  void abandoned(OutboundBatch batch);

  void arrivedLate(OutboundBatch batch);

  void answered(List<Verdict> verdicts);

  void acknowledged(List<Acknowledged> claims);

  void send(List<OutboundBatch> batches);
}
