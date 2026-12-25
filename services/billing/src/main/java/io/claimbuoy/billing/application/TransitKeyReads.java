package io.claimbuoy.billing.application;

import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.crypto.TransitDesk;
import java.util.Optional;

public class TransitKeyReads {

  private final TransitDesk desk;
  private final Audit audit;

  public TransitKeyReads(TransitDesk desk, Audit audit) {
    this.desk = desk;
    this.audit = audit;
  }

  @Audited(AuditAction.TRANSIT_KEY_READ)
  public Optional<byte[]> read(int version, String reader) {
    Optional<byte[]> wrapped = desk.wrapped(version, reader);
    if (wrapped.isPresent()) {
      audit
          .note(AuditSubject.DATA_KEY, null, null)
          .with(AuditField.PURPOSE, "transit")
          .with(AuditField.VERSION, version);
    } else {
      audit.unchanged();
    }
    return wrapped;
  }
}
