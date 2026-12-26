package io.claimbuoy.edi.adapter.out.messaging;

import io.claimbuoy.edi.application.OutboundEvents;
import io.claimbuoy.edi.domain.OutboundBatch;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

@Component
class BatchMessages implements OutboundEvents {

  private record Said(UUID batchId, UUID practiceId) {}

  private record Held(UUID batchId, UUID practiceId, OutboundBatch.State state, String code) {}

  private record Omitted(UUID batchId, UUID practiceId, List<LeftOut> claims) {}

  private record Job(UUID batchId, UUID practiceId, UUID payerId) {}

  private static final int MOST_IN_ONE = 1000;

  private final Outbox outbox;

  BatchMessages(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void sent(OutboundBatch batch) {
    say("BatchSent", batch, new Said(batch.id(), batch.practice()));
  }

  @Override
  public void held(OutboundBatch batch, OutboundBatch.State state, String code) {
    say("BatchHeld", batch, new Held(batch.id(), batch.practice(), state, code));
  }

  @Override
  public void leftOut(OutboundBatch batch, List<LeftOut> claims) {
    outbox.publish(
        IntStream.iterate(0, from -> from < claims.size(), from -> from + MOST_IN_ONE)
            .mapToObj(from -> claims.subList(from, Math.min(from + MOST_IN_ONE, claims.size())))
            .map(
                part ->
                    message(
                        "BatchClaimsOmitted",
                        batch,
                        new Omitted(batch.id(), batch.practice(), part)))
            .toList());
  }

  @Override
  public void abandoned(OutboundBatch batch) {
    say("BatchAbandoned", batch, new Said(batch.id(), batch.practice()));
  }

  @Override
  public void arrivedLate(OutboundBatch batch) {
    say("BatchArrivedLate", batch, new Said(batch.id(), batch.practice()));
  }

  @Override
  public void send(List<OutboundBatch> batches) {
    outbox.enqueue(
        batches.stream()
            .map(
                batch ->
                    new Message(
                        "cb.edi.send-batch",
                        "SendBatch",
                        batch.id(),
                        batch.practice(),
                        new Job(batch.id(), batch.practice(), batch.payer())))
            .toList());
  }

  private void say(String type, OutboundBatch batch, Object payload) {
    outbox.publish(List.of(message(type, batch, payload)));
  }

  private static Message message(String type, OutboundBatch batch, Object payload) {
    return new Message("cb.edi.answer.v1", type, batch.id(), batch.practice(), payload);
  }
}
