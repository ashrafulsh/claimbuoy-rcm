package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.AdjustmentGroup;
import io.claimbuoy.billing.domain.AdjustmentRole;
import io.claimbuoy.billing.domain.AdjustmentRole.Mapping;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.transaction.annotation.Transactional;

public class AdjustmentRoles {

  private static final Pattern REASON = Pattern.compile("[A-Z0-9]{1,5}");

  private final AdjustmentRoleStore store;
  private final PayerStore payers;
  private final ReferenceEvents events;
  private final Audit audit;

  public AdjustmentRoles(
      AdjustmentRoleStore store, PayerStore payers, ReferenceEvents events, Audit audit) {
    this.store = store;
    this.payers = payers;
    this.events = events;
    this.audit = audit;
  }

  @Audited(AuditAction.ADJUSTMENT_ROLE_ADDED)
  @Transactional
  public Mapping add(UUID payer, AdjustmentGroup group, String reason, AdjustmentRole role) {
    check(
            new Faults()
                .unless(
                    payer == null || payers.find(payer).isPresent(),
                    "#/payerId",
                    "Choose a payer from the list.")
                .unless(group != null, "#/group", "Choose a group.")
                .matches(reason, REASON, "#/reasonCode", "Write 1 to 5 capital letters or digits."),
            role)
        .raise();
    Mapping added = store.add(payer, group, reason, role);
    audit
        .note(AuditSubject.ADJUSTMENT_ROLE, added.id(), null)
        .with(AuditField.PAYER, payer)
        .with(AuditField.ADJUSTMENT_GROUP, group)
        .with(AuditField.CODE, reason)
        .with(AuditField.ROLE, role);
    events.changed(added);
    return added;
  }

  @Audited(AuditAction.ADJUSTMENT_ROLE_CHANGED)
  @Transactional
  public Mapping change(UUID id, String ifMatch, AdjustmentRole role) {
    Mapping known = store.find(id).orElseThrow(Problems::notFound);
    EntityTags.require(ifMatch, known.version());
    check(new Faults(), role).raise();
    audit
        .note(AuditSubject.ADJUSTMENT_ROLE, id, null)
        .with(AuditField.CODE, known.reasonCode())
        .changed(AuditField.ROLE, known.role(), role);
    Mapping changed =
        store.save(
            new Mapping(
                id,
                known.payerId(),
                known.payerName(),
                known.group(),
                known.reasonCode(),
                role,
                known.version()));
    events.changed(changed);
    return changed;
  }

  @Transactional(readOnly = true)
  public Page<Mapping> page(String cursor, Integer limit) {
    int size = Page.size(limit);
    return Page.of(
        store.after(Page.after(cursor), size + 1),
        size,
        mapping -> "%-5s".formatted(mapping.reasonCode()) + mapping.id());
  }

  private static Faults check(Faults faults, AdjustmentRole role) {
    return faults.unless(
        role != null && role != AdjustmentRole.UNMAPPED, "#/role", "Choose a meaning.");
  }
}
