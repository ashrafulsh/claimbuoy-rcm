package io.claimbuoy.platform.audit;

import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

public class Deeds {

  private final Audit audit;

  Deeds(Audit audit) {
    this.audit = audit;
  }

  @Audited(AuditAction.PRACTICE_CHANGED)
  @Transactional
  public void rename(UUID practice, String before, String after, int entries) {
    for (int entry = 0; entry < entries; entry++) {
      audit
          .note(AuditSubject.PRACTICE, practice, practice)
          .changed(AuditField.NAME, before, after)
          .changed(AuditField.NPI, "9000000015", "9000000015");
    }
  }

  @Audited(AuditAction.PRACTICE_CHANGED)
  @Transactional
  public void renameAndFail(UUID practice) {
    audit.note(AuditSubject.PRACTICE, practice, practice);
    throw new IllegalStateException("failed on purpose");
  }

  @Audited(AuditAction.PRACTICE_CHANGED)
  @Transactional
  public void renameAfterATry(UUID practice, TransactionTemplate apart) {
    audit.note(AuditSubject.PRACTICE, practice, practice).with(AuditField.NAME, "first");
    apart.executeWithoutResult(
        status -> {
          audit.note(AuditSubject.PRACTICE, practice, practice).with(AuditField.NAME, "undone");
          status.setRollbackOnly();
        });
    apart.executeWithoutResult(
        status ->
            audit.note(AuditSubject.PRACTICE, practice, practice).with(AuditField.NAME, "kept"));
  }

  @Audited(AuditAction.PRACTICE_CHANGED)
  @Transactional
  public void forget() {}

  @Audited(AuditAction.PRACTICE_CHANGED)
  @Transactional
  public void changeNothing() {
    audit.unchanged();
  }

  @Audited(AuditAction.PRACTICE_CHANGED)
  @Transactional(readOnly = true)
  public String look(UUID practice) {
    audit.note(AuditSubject.PRACTICE, practice, practice);
    return "seen";
  }

  @Transactional
  public void noteWithoutAnAction() {
    audit.note(AuditSubject.PRACTICE, UUID.randomUUID(), null);
  }
}
