package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.FileStore.Contents;
import io.claimbuoy.edi.application.FileStore.Filter;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.RawFile.State;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.io.InputStream;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;

public class Files {

  private final FileStore store;
  private final PartnerStore partners;
  private final Intake intake;
  private final Audit audit;
  private final TransactionTemplate transaction;

  public Files(
      FileStore store,
      PartnerStore partners,
      Intake intake,
      Audit audit,
      TransactionTemplate transaction) {
    this.store = store;
    this.partners = partners;
    this.intake = intake;
    this.audit = audit;
    this.transaction = transaction;
  }

  public Page<RawFile> page(Filter filter, String cursor, Integer limit) {
    int size = Page.size(limit);
    UUID last = Page.afterId(cursor);
    return Page.of(
        transaction.execute(status -> store.before(filter, last, size + 1)),
        size,
        file -> file.id().toString());
  }

  public RawFile get(UUID id) {
    return transaction.execute(status -> store.find(id)).orElseThrow(Problems::notFound);
  }

  public Contents contents(UUID id) {
    return transaction.execute(status -> store.contents(id));
  }

  @Audited(AuditAction.FILE_UPLOADED)
  public RawFile upload(UUID partner, String name, InputStream content) {
    Partner known =
        transaction.execute(status -> partners.find(partner)).orElseThrow(Problems::notFound);
    new Faults().text(name, "#/name", 1, 200).raise();
    UUID taken =
        intake
            .take(
                known.id(),
                name,
                content,
                file ->
                    audit
                        .note(AuditSubject.FILE, file, null)
                        .with(AuditField.PARTNER, partner)
                        .with(AuditField.NAME, name))
            .orElseThrow(
                () ->
                    Problems.refusal(
                        HttpStatus.CONTENT_TOO_LARGE,
                        "file-too-large",
                        "A file may have at most 50 MB."));
    return get(taken);
  }

  @Audited(AuditAction.FILE_CONTENT_READ)
  public InputStream content(UUID id) {
    if (!TenantContext.require().allPractices()) {
      throw Problems.refusal(
          HttpStatus.FORBIDDEN,
          "all-practices-needed",
          "A file may hold patients of every practice. Only a person with access to all practices"
              + " may open it.");
    }
    RawFile file = get(id);
    UUID holder = file.duplicateOf() == null ? id : file.duplicateOf();
    if (file.reason() == RawFile.Reason.TOO_LARGE) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "content-not-kept", "This file was too large to keep.");
    }
    transaction.executeWithoutResult(
        status -> audit.note(AuditSubject.FILE, id, null).with(AuditField.NAME, file.name()));
    return new StoredContent(store, transaction, holder, file.size(), file.sha256());
  }

  @Audited(AuditAction.FILE_RELEASED)
  public RawFile release(UUID id, String because) {
    new Faults().text(because, "#/reason", 10, 500).raise();
    RawFile file = get(id);
    if (file.state() != State.QUARANTINED
        || file.direction() != RawFile.Direction.IN
        || !file.reason().isForAPerson()) {
      throw notHeld();
    }
    transaction.executeWithoutResult(
        status -> {
          if (!store.release(id, file.reason())) {
            throw notHeld();
          }
          intake.process(id);
          audit
              .note(AuditSubject.FILE, id, null)
              .with(AuditField.NAME, file.name())
              .with(AuditField.STATUS, file.reason())
              .with(AuditField.REASON, because);
        });
    return get(id);
  }

  private static RuntimeException notHeld() {
    return Problems.refusal(
        HttpStatus.CONFLICT, "file-not-held", "Only a file in quarantine can be released.");
  }
}
