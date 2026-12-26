package io.claimbuoy.edi.adapter.in.web;

import io.claimbuoy.edi.adapter.in.web.generated.OutboundBatch;
import io.claimbuoy.edi.adapter.in.web.generated.OutboundBatchPage;
import io.claimbuoy.edi.adapter.in.web.generated.OutboundBatchState;
import io.claimbuoy.edi.adapter.in.web.generated.OutboundBatchesApi;
import io.claimbuoy.edi.application.OutboundBatches;
import io.claimbuoy.edi.application.OutboundStore.Filter;
import io.claimbuoy.edi.domain.OutboundBatch.State;
import io.claimbuoy.platform.web.Page;
import java.time.Clock;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OutboundController implements OutboundBatchesApi {

  private final OutboundBatches batches;
  private final Clock clock;

  OutboundController(OutboundBatches batches, Clock clock) {
    this.batches = batches;
    this.clock = clock;
  }

  @Override
  public ResponseEntity<OutboundBatchPage> listOutboundBatches(
      Integer limit, String cursor, UUID practiceId, OutboundBatchState state) {
    Page<io.claimbuoy.edi.domain.OutboundBatch> page =
        batches.page(
            new Filter(practiceId, state == null ? null : State.valueOf(state.name())),
            cursor,
            limit);
    return ResponseEntity.ok(
        new OutboundBatchPage(page.items().stream().map(this::shown).toList()).next(page.next()));
  }

  @Override
  public ResponseEntity<OutboundBatch> getOutboundBatch(UUID id) {
    return ResponseEntity.ok(shown(batches.get(id)));
  }

  @Override
  public ResponseEntity<OutboundBatch> sendBatchAgain(UUID id) {
    return ResponseEntity.ok(shown(batches.sendAgain(id)));
  }

  @Override
  public ResponseEntity<OutboundBatch> markBatchNotSent(UUID id) {
    return ResponseEntity.ok(shown(batches.markNotSent(id)));
  }

  private OutboundBatch shown(io.claimbuoy.edi.domain.OutboundBatch batch) {
    return new OutboundBatch(
            batch.id(),
            batch.practice(),
            batch.payer(),
            OutboundBatchState.valueOf(batch.state().name()),
            batch.stateAt(),
            batch.claims(),
            batch.maySendAgain(),
            batch.mayBeGivenUp(clock.instant()))
        .code(batch.code())
        .fileId(batch.file())
        .controlNumber(batch.controlNumber())
        .lastSendingAt(batch.lastPutAt())
        .lastAnswer(batch.lastAnswer())
        .lastAnswerAt(batch.lastAnswerAt())
        .sentAt(batch.sentAt());
  }
}
