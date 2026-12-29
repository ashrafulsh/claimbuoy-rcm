package io.claimbuoy.platform.audit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class Audit {

  static final class Running {
    private final AuditAction action;
    private final List<AuditNote> read = new ArrayList<>();
    private boolean answered;

    Running(AuditAction action) {
      this.action = action;
    }
  }

  private final class Collected implements TransactionSynchronization {
    private final List<AuditNote> notes = new ArrayList<>();
    private final Map<Object, Integer> savepoints = new HashMap<>();

    @Override
    public void savepoint(Object savepoint) {
      savepoints.put(savepoint, notes.size());
    }

    @Override
    public void savepointRollback(Object savepoint) {
      int kept = savepoints.getOrDefault(savepoint, 0);
      notes.subList(kept, notes.size()).clear();
    }

    @Override
    public void beforeCommit(boolean readOnly) {
      flush.run();
      trail.write(notes);
    }
  }

  static final ScopedValue<Running> RUNNING = ScopedValue.newInstance();

  private final AuditTrail trail;
  private final Runnable flush;

  Audit(AuditTrail trail, Runnable flush) {
    this.trail = trail;
    this.flush = flush;
  }

  public AuditNote note(AuditSubject subject, UUID id, UUID practice) {
    if (!isWriting()) {
      return shown(subject, id, practice);
    }
    Running running = running();
    running.answered = true;
    AuditNote note = new AuditNote(running.action, subject, id, practice);
    collected().notes.add(note);
    return note;
  }

  public AuditNote shown(AuditSubject subject, UUID id, UUID practice) {
    Running running = running();
    running.answered = true;
    AuditNote note = new AuditNote(running.action, subject, id, practice);
    running.read.add(note);
    return note;
  }

  public void unchanged() {
    running().answered = true;
  }

  public void record(
      AuditAction action, AuditSubject subject, UUID id, Consumer<AuditNote> details) {
    AuditNote note = new AuditNote(action, subject, id, null);
    details.accept(note);
    if (isWriting()) {
      collected().notes.add(note);
    } else {
      trail.writeAlone(List.of(note));
    }
  }

  public void denied(AuditSubject subject, UUID id, Consumer<AuditNote> details) {
    record(AuditAction.ACCESS_DENIED, subject, id, note -> details.accept(note.denied()));
  }

  void finish(Running running) {
    if (!running.answered) {
      throw new IllegalStateException(running.action + " says nothing for the audit trail");
    }
    if (!running.read.isEmpty()) {
      trail.writeAlone(running.read);
    }
  }

  private static boolean isWriting() {
    return TransactionSynchronizationManager.isActualTransactionActive()
        && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
  }

  private static Running running() {
    if (!RUNNING.isBound()) {
      throw new IllegalStateException("an audit entry needs a method with @Audited");
    }
    return RUNNING.get();
  }

  private Collected collected() {
    for (TransactionSynchronization known :
        TransactionSynchronizationManager.getSynchronizations()) {
      if (known instanceof Collected here) {
        return here;
      }
    }
    Collected here = new Collected();
    TransactionSynchronizationManager.registerSynchronization(here);
    return here;
  }
}
