package io.claimbuoy.billing.application;

import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.web.Grants;
import io.claimbuoy.platform.web.GrantsSource;
import java.util.Set;
import java.util.UUID;

public class SignIns {

  private final GrantsSource grants;
  private final Audit audit;

  public SignIns(GrantsSource grants, Audit audit) {
    this.grants = grants;
    this.audit = audit;
  }

  public void signedIn(UUID tenant, UUID subject) {
    record(AuditAction.SIGNED_IN, tenant, subject);
  }

  public void signedOut(UUID tenant, UUID subject) {
    record(AuditAction.SIGNED_OUT, tenant, subject);
  }

  private void record(AuditAction action, UUID tenant, UUID subject) {
    UUID person =
        tenant.equals(TenantScope.SYSTEM)
            ? subject
            : grants.of(tenant, subject).map(Grants::user).orElse(null);
    TenantContext.run(
        new TenantScope(tenant, person, true, Set.of()),
        () ->
            audit.record(
                action,
                AuditSubject.SESSION,
                null,
                note -> note.with(AuditField.SUBJECT, person == null ? subject : null)));
  }
}
