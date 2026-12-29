package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.LedgerTaskStore.Entry;
import io.claimbuoy.ledger.application.LedgerTaskStore.EntryState;
import io.claimbuoy.ledger.application.LedgerTaskStore.Task;
import io.claimbuoy.ledger.application.LedgerTaskStore.TaskKind;
import io.claimbuoy.ledger.application.LedgerTaskStore.TaskState;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

public class LedgerTasks {

  private static final int SHORTEST_NOTE = 10;
  private static final int LONGEST_NOTE = 500;
  private static final int LONGEST_NUMBER = 50;
  private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

  private final LedgerTaskStore store;
  private final Audit audit;

  public LedgerTasks(LedgerTaskStore store, Audit audit) {
    this.store = store;
    this.audit = audit;
  }

  @Audited(AuditAction.POSTING_VIEWED)
  @Transactional(readOnly = true)
  public Page<Task> tasks(
      UUID practice, TaskKind kind, TaskState state, Integer limit, String cursor) {
    int size = Page.size(limit);
    List<Task> found = store.tasks(practice, kind, state, Page.afterId(cursor), size + 1);
    listed(practice, Math.min(found.size(), size));
    return Page.of(found, size, one -> one.id().toString());
  }

  @Audited(AuditAction.POSTING_VIEWED)
  @Transactional(readOnly = true)
  public Page<Entry> entries(UUID practice, EntryState state, Integer limit, String cursor) {
    int size = Page.size(limit);
    List<Entry> found = store.entries(practice, state, Page.afterId(cursor), size + 1);
    listed(practice, Math.min(found.size(), size));
    return Page.of(found, size, one -> one.id().toString());
  }

  private void listed(UUID practice, int count) {
    audit.note(AuditSubject.PRACTICE, practice, practice).with(AuditField.COUNT, count);
  }

  @Audited(AuditAction.LEDGER_TASK_CLOSED)
  @Transactional
  public Task close(UUID id, String note) {
    note(note);
    Task task = store.hold(id).orElseThrow(Problems::notFound);
    if (task.state() == TaskState.DONE) {
      throw Problems.refusal(HttpStatus.CONFLICT, "task-closed", "This task is closed already.");
    }
    store.close(id, note);
    audit
        .note(AuditSubject.LEDGER_TASK, id, task.practice())
        .with(AuditField.KIND, task.kind())
        .with(AuditField.REASON, "given");
    return store.hold(id).orElseThrow();
  }

  @Audited(AuditAction.TAKEBACK_LINKED)
  @Transactional
  public Entry link(UUID id, String payerClaimNumber) {
    new Faults()
        .text(payerClaimNumber, "#/payerClaimNumber", 1, LONGEST_NUMBER)
        .unless(
            payerClaimNumber == null || !CONTROL.matcher(payerClaimNumber).find(),
            "#/payerClaimNumber",
            "Write one line of text.")
        .raise();
    Entry entry = held(id, EntryState.OPEN);
    new Faults()
        .unless(
            store.link(id, payerClaimNumber.strip()),
            "#/payerClaimNumber",
            "This payer has taken back no claim with this number.")
        .raise();
    return changed(entry, EntryState.LINKED);
  }

  @Audited(AuditAction.LEDGER_TASK_CLOSED)
  @Transactional
  public Entry review(UUID id, String note) {
    note(note);
    Entry entry = held(id, EntryState.REVIEW);
    store.reviewed(id, note);
    return changed(entry, EntryState.DONE);
  }

  private Entry held(UUID id, EntryState wanted) {
    Entry entry = store.holdEntry(id).orElseThrow(Problems::notFound);
    if (entry.state() != wanted) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "entry-changed", "This cannot be done with the entry any more.");
    }
    return entry;
  }

  private Entry changed(Entry entry, EntryState state) {
    audit
        .note(AuditSubject.PROVIDER_ADJUSTMENT, entry.id(), entry.practice())
        .with(AuditField.STATUS, state);
    return store.holdEntry(entry.id()).orElseThrow();
  }

  private static void note(String note) {
    new Faults()
        .text(note, "#/note", SHORTEST_NOTE, LONGEST_NOTE)
        .unless(note == null || !CONTROL.matcher(note).find(), "#/note", "Write one line of text.")
        .raise();
  }
}
