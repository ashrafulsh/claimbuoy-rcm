package io.claimbuoy.fixture.application;

import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

public class AuditedWrites {

  private final TransactionTemplate transaction;

  AuditedWrites(TransactionTemplate transaction) {
    this.transaction = transaction;
  }

  @Audited(AuditAction.PRACTICE_CHANGED)
  @Transactional
  public void change() {}

  @Audited(AuditAction.PRACTICE_CHANGED)
  public void changeInSteps() {
    transaction.executeWithoutResult(status -> {});
  }

  @NotAudited(because = "it only counts")
  @Transactional
  public void count() {}

  @Transactional(readOnly = true)
  public void look() {}
}
