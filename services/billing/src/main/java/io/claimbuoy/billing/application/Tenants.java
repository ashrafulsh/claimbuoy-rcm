package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.People.NewPerson;
import io.claimbuoy.billing.domain.Tenant;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.tenancy.TenantSwitch;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Permissions;
import io.claimbuoy.platform.web.Problems;
import java.util.List;
import java.util.Set;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

public class Tenants {

  private final TenantStore store;
  private final People people;
  private final TenantSwitch tenants;
  private final ReferenceEvents events;
  private final Audit audit;

  public Tenants(
      TenantStore store, People people, TenantSwitch tenants, ReferenceEvents events, Audit audit) {
    this.store = store;
    this.people = people;
    this.tenants = tenants;
    this.events = events;
    this.audit = audit;
  }

  @Audited(AuditAction.TENANT_ADDED)
  @Transactional
  public Tenant add(
      String name, String username, String administrator, String email, String password) {
    new Faults().text(name, "#/name", 1, 120).raise();
    Tenant added = store.add(name);
    TenantScope first =
        new TenantScope(added.id(), TenantContext.require().actor(), true, Set.of());
    NewPerson person =
        new NewPerson(
            username,
            administrator,
            email,
            password,
            List.of(Permissions.TENANT_ADMIN),
            true,
            List.of());
    try {
      tenants.call(
          first,
          () -> {
            events.changed(added);
            audit.note(AuditSubject.TENANT, added.id(), null).with(AuditField.NAME, name);
            return people.add(person);
          });
    } catch (ErrorResponseException refused) {
      throw Problems.below(refused, "administrator");
    }
    return added;
  }

  @Transactional(readOnly = true)
  public Page<Tenant> page(String cursor, Integer limit) {
    int size = Page.size(limit);
    return Page.of(store.after(Page.after(cursor), size + 1), size, Tenant::name);
  }
}
