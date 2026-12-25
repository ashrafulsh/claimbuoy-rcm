package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Npi;
import io.claimbuoy.billing.domain.Provider;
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

public class Providers {

  private static final Pattern TAXONOMY = Pattern.compile("[A-Z0-9]{10}");

  private final ProviderStore store;
  private final PracticeStore practices;
  private final TenantStore tenants;
  private final Audit audit;

  public Providers(ProviderStore store, PracticeStore practices, TenantStore tenants, Audit audit) {
    this.store = store;
    this.practices = practices;
    this.tenants = tenants;
    this.audit = audit;
  }

  @Audited(AuditAction.PROVIDER_ADDED)
  @Transactional
  public Provider add(
      UUID practice, String npi, String firstName, String lastName, String taxonomy) {
    Npi.Fault wrong = Npi.fault(npi, tenants.isDemo());
    check(
            new Faults()
                .unless(
                    practice != null && practices.find(practice).isPresent(),
                    "#/practiceId",
                    "Choose a practice from the list.")
                .unless(wrong == null, "#/npi", wrong == null ? "" : wrong.text()),
            firstName,
            lastName,
            taxonomy)
        .raise();
    Provider added = store.add(practice, npi, firstName, lastName, taxonomy);
    audit
        .note(AuditSubject.PROVIDER, added.id(), practice)
        .with(AuditField.NPI, npi)
        .with(AuditField.NAME, firstName + " " + lastName)
        .with(AuditField.TAXONOMY, taxonomy);
    return added;
  }

  @Audited(AuditAction.PROVIDER_CHANGED)
  @Transactional
  public Provider change(
      UUID id,
      String ifMatch,
      String firstName,
      String lastName,
      String taxonomy,
      Provider.Status status) {
    Provider known = get(id);
    EntityTags.require(ifMatch, known.version());
    check(new Faults(), firstName, lastName, taxonomy)
        .unless(status != null, "#/status", "Choose a state.")
        .raise();
    audit
        .note(AuditSubject.PROVIDER, id, known.practiceId())
        .changed(
            AuditField.NAME, known.firstName() + " " + known.lastName(), firstName + " " + lastName)
        .changed(AuditField.TAXONOMY, known.taxonomy(), taxonomy)
        .changed(AuditField.STATUS, known.status(), status);
    return store.save(
        new Provider(
            id,
            known.practiceId(),
            known.npi(),
            firstName,
            lastName,
            taxonomy,
            status,
            known.version()));
  }

  @Transactional(readOnly = true)
  public Provider get(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  @Transactional(readOnly = true)
  public Page<Provider> page(UUID practice, String text, String cursor, Integer limit) {
    if (text != null) {
      new Faults().search(text, "#/q", 60).raise();
    }
    int size = Page.size(limit);
    return Page.of(
        store.after(Page.after(cursor), practice, text, size + 1),
        size,
        provider -> provider.npi() + provider.practiceId());
  }

  private static Faults check(Faults faults, String firstName, String lastName, String taxonomy) {
    return faults
        .text(firstName, "#/firstName", 1, 60)
        .text(lastName, "#/lastName", 1, 60)
        .unless(
            taxonomy == null || TAXONOMY.matcher(taxonomy).matches(),
            "#/taxonomy",
            "Write the 10 letters and digits of the taxonomy, or leave it empty.");
  }
}
