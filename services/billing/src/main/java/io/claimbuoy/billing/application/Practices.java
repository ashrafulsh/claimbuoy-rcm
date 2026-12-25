package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Npi;
import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.ZoneId;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.transaction.annotation.Transactional;

public class Practices {

  private static final Pattern CODE = Pattern.compile("[A-Z0-9]{2,12}");

  private final PracticeStore store;
  private final TenantStore tenants;
  private final ReferenceEvents events;
  private final Audit audit;

  public Practices(PracticeStore store, TenantStore tenants, ReferenceEvents events, Audit audit) {
    this.store = store;
    this.tenants = tenants;
    this.events = events;
    this.audit = audit;
  }

  @Audited(AuditAction.PRACTICE_ADDED)
  @Transactional
  public Practice add(String code, String name, String npi, String timeZone) {
    Faults faults =
        new Faults().matches(code, CODE, "#/code", "Write 2 to 12 capital letters or digits.");
    check(faults, name, npi, timeZone).raise();
    Practice added = store.add(code, name, npi, timeZone);
    audit
        .note(AuditSubject.PRACTICE, added.id(), added.id())
        .with(AuditField.CODE, code)
        .with(AuditField.NAME, name)
        .with(AuditField.NPI, npi)
        .with(AuditField.TIME_ZONE, timeZone);
    return announced(added);
  }

  @Audited(AuditAction.PRACTICE_CHANGED)
  @Transactional
  public Practice change(
      UUID id, String ifMatch, String name, String npi, String timeZone, Practice.Status status) {
    Practice known = get(id);
    EntityTags.require(ifMatch, known.version());
    check(new Faults(), name, npi, timeZone)
        .unless(status != null, "#/status", "Choose a state.")
        .raise();
    audit
        .note(AuditSubject.PRACTICE, id, id)
        .changed(AuditField.NAME, known.name(), name)
        .changed(AuditField.NPI, known.npi(), npi)
        .changed(AuditField.TIME_ZONE, known.timeZone(), timeZone)
        .changed(AuditField.STATUS, known.status(), status);
    return announced(
        store.save(new Practice(id, known.code(), name, npi, timeZone, status, known.version())));
  }

  private Practice announced(Practice practice) {
    events.changed(practice);
    return practice;
  }

  @Transactional(readOnly = true)
  public Practice get(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  @Transactional(readOnly = true)
  public Page<Practice> page(String cursor, Integer limit) {
    int size = Page.size(limit);
    return Page.of(store.after(Page.after(cursor), size + 1), size, Practice::code);
  }

  private Faults check(Faults faults, String name, String npi, String timeZone) {
    Npi.Fault wrong = Npi.fault(npi, tenants.isDemo());
    return faults
        .text(name, "#/name", 1, 120)
        .unless(wrong == null, "#/npi", wrong == null ? "" : wrong.text())
        .unless(
            timeZone != null && ZoneId.getAvailableZoneIds().contains(timeZone),
            "#/timeZone",
            "Choose a time zone from the list.");
  }
}
