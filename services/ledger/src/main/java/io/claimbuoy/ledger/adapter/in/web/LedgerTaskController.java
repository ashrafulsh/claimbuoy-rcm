package io.claimbuoy.ledger.adapter.in.web;

import io.claimbuoy.ledger.adapter.in.web.generated.LedgerTask;
import io.claimbuoy.ledger.adapter.in.web.generated.LedgerTaskKind;
import io.claimbuoy.ledger.adapter.in.web.generated.LedgerTaskPage;
import io.claimbuoy.ledger.adapter.in.web.generated.LedgerTaskState;
import io.claimbuoy.ledger.adapter.in.web.generated.LedgerTasksApi;
import io.claimbuoy.ledger.adapter.in.web.generated.Note;
import io.claimbuoy.ledger.adapter.in.web.generated.ProviderAdjustment;
import io.claimbuoy.ledger.adapter.in.web.generated.ProviderAdjustmentPage;
import io.claimbuoy.ledger.adapter.in.web.generated.ProviderAdjustmentState;
import io.claimbuoy.ledger.adapter.in.web.generated.TakebackLink;
import io.claimbuoy.ledger.application.LedgerTaskStore.Entry;
import io.claimbuoy.ledger.application.LedgerTaskStore.EntryState;
import io.claimbuoy.ledger.application.LedgerTaskStore.Task;
import io.claimbuoy.ledger.application.LedgerTaskStore.TaskKind;
import io.claimbuoy.ledger.application.LedgerTaskStore.TaskState;
import io.claimbuoy.ledger.application.LedgerTasks;
import io.claimbuoy.platform.web.Page;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LedgerTaskController implements LedgerTasksApi {

  private final LedgerTasks tasks;

  LedgerTaskController(LedgerTasks tasks) {
    this.tasks = tasks;
  }

  @Override
  public ResponseEntity<LedgerTaskPage> listLedgerTasks(
      UUID practiceId, LedgerTaskKind kind, LedgerTaskState state, Integer limit, String cursor) {
    Page<Task> page =
        tasks.tasks(
            practiceId,
            kind == null ? null : TaskKind.valueOf(kind.name()),
            state == null ? TaskState.OPEN : TaskState.valueOf(state.name()),
            limit,
            cursor);
    return ResponseEntity.ok(
        new LedgerTaskPage(page.items().stream().map(LedgerTaskController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<LedgerTask> closeLedgerTask(UUID id, Note note) {
    return ResponseEntity.ok(shown(tasks.close(id, note.getNote())));
  }

  @Override
  public ResponseEntity<ProviderAdjustmentPage> listProviderAdjustments(
      UUID practiceId, ProviderAdjustmentState state, Integer limit, String cursor) {
    Page<Entry> page =
        tasks.entries(
            practiceId, state == null ? null : EntryState.valueOf(state.name()), limit, cursor);
    return ResponseEntity.ok(
        new ProviderAdjustmentPage(page.items().stream().map(LedgerTaskController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<ProviderAdjustment> linkProviderAdjustment(UUID id, TakebackLink link) {
    return ResponseEntity.ok(shown(tasks.link(id, link.getPayerClaimNumber())));
  }

  @Override
  public ResponseEntity<ProviderAdjustment> reviewProviderAdjustment(UUID id, Note note) {
    return ResponseEntity.ok(shown(tasks.review(id, note.getNote())));
  }

  private static LedgerTask shown(Task task) {
    return new LedgerTask(
            task.id(),
            task.practice(),
            LedgerTaskKind.valueOf(task.kind().name()),
            LedgerTaskState.valueOf(task.state().name()),
            task.createdAt())
        .payerName(task.payerName())
        .number(task.number())
        .claimId(task.claim())
        .remittanceId(task.remittance())
        .dueOn(task.dueOn())
        .note(task.note());
  }

  private static ProviderAdjustment shown(Entry entry) {
    return new ProviderAdjustment(
            entry.id(),
            entry.practice(),
            entry.remittance(),
            entry.trace(),
            entry.paymentDate(),
            entry.reason(),
            entry.cents(),
            ProviderAdjustmentState.valueOf(entry.state().name()))
        .payerName(entry.payerName())
        .reference(entry.reference())
        .claimId(entry.claim())
        .number(entry.number());
  }
}
