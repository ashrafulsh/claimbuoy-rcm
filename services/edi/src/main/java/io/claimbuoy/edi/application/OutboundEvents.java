package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.OutboundBatch;
import java.util.List;
import java.util.UUID;

public interface OutboundEvents {

  record LeftOut(UUID submissionId, String field, String code) {}

  void sent(OutboundBatch batch);

  void held(OutboundBatch batch, OutboundBatch.State state, String code);

  void leftOut(OutboundBatch batch, List<LeftOut> claims);

  void abandoned(OutboundBatch batch);

  void arrivedLate(OutboundBatch batch);

  void send(List<OutboundBatch> batches);
}
