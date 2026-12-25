package io.claimbuoy.billing.application;

import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Problems;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.transaction.annotation.Transactional;

public class TaxIds {

  private static final Pattern FORM = Pattern.compile("[0-9]{9}");

  private final TaxIdStore store;
  private final PracticeStore practices;
  private final Audit audit;

  public TaxIds(TaxIdStore store, PracticeStore practices, Audit audit) {
    this.store = store;
    this.practices = practices;
    this.audit = audit;
  }

  @Audited(AuditAction.TAX_ID_CHANGED)
  @Transactional
  public String change(UUID practice, String taxId) {
    requirePractice(practice);
    new Faults().matches(taxId, FORM, "#/taxId", "Write the 9 digits of the tax id.").raise();
    store.keep(practice, taxId);
    audit.note(AuditSubject.PRACTICE, practice, practice).with(AuditField.TAX_ID, taxId);
    return masked(taxId);
  }

  @Transactional(readOnly = true)
  public Optional<String> masked(UUID practice) {
    requirePractice(practice);
    return store.of(practice).map(TaxIds::masked);
  }

  @Audited(AuditAction.TAX_ID_READ)
  @Transactional(readOnly = true)
  public String full(UUID practice) {
    requirePractice(practice);
    String taxId = store.of(practice).orElseThrow(Problems::notFound);
    audit.note(AuditSubject.PRACTICE, practice, practice);
    return taxId;
  }

  private void requirePractice(UUID practice) {
    practices.find(practice).orElseThrow(Problems::notFound);
  }

  private static String masked(String taxId) {
    return "*****" + taxId.substring(5);
  }
}
