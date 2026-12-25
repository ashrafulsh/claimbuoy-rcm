package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.billing.domain.CodeSet.BadRow;
import io.claimbuoy.billing.domain.CodeSet.Status;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import io.micrometer.core.instrument.Timer;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

public class CodeSets {

  public record Wanted(
      CodeSet.Kind kind,
      String name,
      String version,
      LocalDate first,
      LocalDate last,
      String source,
      boolean attested,
      String attestedBy) {}

  private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9._-]{1,30}");

  private final CodeSetStore store;
  private final Audit audit;
  private final Clock clock;
  private final Timer loads;
  private final TransactionTemplate transaction;

  public CodeSets(
      CodeSetStore store, Audit audit, Clock clock, Timer loads, TransactionTemplate transaction) {
    this.store = store;
    this.audit = audit;
    this.clock = clock;
    this.loads = loads;
    this.transaction = transaction;
  }

  @Audited(AuditAction.CODE_SET_ADDED)
  public CodeSet add(Wanted wanted) {
    new Faults()
        .unless(wanted.kind() != null, "#/kind", "Choose a kind.")
        .text(wanted.name(), "#/name", 1, 120)
        .matches(
            wanted.version(),
            VERSION,
            "#/version",
            "Write 1 to 30 letters, digits, dots, dashes or underscores.")
        .unless(wanted.first() != null, "#/firstDay", "Choose the first day.")
        .unless(
            wanted.first() == null || Days.areInOrder(wanted.first(), wanted.last()),
            "#/lastDay",
            "The last day is before the first day.")
        .text(wanted.source(), "#/source", 1, 200)
        .unless(
            wanted.attested(),
            "#/licenceAttested",
            "Confirm that your organisation holds the licence for this list.")
        .text(wanted.attestedBy(), "#/attestedBy", 1, 120)
        .raise();
    return transaction.execute(
        status -> {
          CodeSet added =
              store.add(
                  new CodeSet(
                      null,
                      wanted.kind(),
                      wanted.name(),
                      wanted.version(),
                      new Days(wanted.first(), wanted.last()),
                      wanted.source(),
                      wanted.attestedBy(),
                      clock.instant(),
                      Status.UPLOADED,
                      0,
                      List.of()));
          audit
              .note(AuditSubject.CODE_SET, added.id(), null)
              .with(AuditField.KIND, wanted.kind())
              .with(AuditField.NAME, wanted.name())
              .with(AuditField.VERSION, wanted.version())
              .with(AuditField.ATTESTED_BY, wanted.attestedBy());
          return added;
        });
  }

  @Audited(AuditAction.CODE_SET_LOADED)
  public CodeSet load(UUID id, InputStream content) {
    CodeSet set = get(id);
    UUID load = UUID.randomUUID();
    if (!transaction.execute(status -> store.beginLoad(id, load))) {
      throw refused("load-not-possible", "This list is loading right now or was loaded before.");
    }
    Timer.Sample begun = Timer.start();
    try {
      transaction.executeWithoutResult(status -> store.clear(set, load));
      CodeFile file = new CodeFile(set.kind(), content);
      file.read(slice -> file.refuse(transaction.execute(status -> store.store(set, load, slice))));
      if (file.bad().isEmpty()) {
        file.refuse(transaction.execute(status -> store.overlaps(set)));
      }
      return end(set, load, file.rows(), file.bad());
    } catch (RuntimeException | Error broken) {
      transaction.executeWithoutResult(status -> store.abandonLoad(id, load));
      throw broken;
    } finally {
      begun.stop(loads);
    }
  }

  private CodeSet end(CodeSet set, UUID load, long rows, List<BadRow> bad) {
    Status reached = bad.isEmpty() ? Status.CHECKED : Status.REFUSED;
    return transaction.execute(
        status -> {
          if (reached == Status.REFUSED) {
            store.clear(set, load);
          }
          audit
              .note(AuditSubject.CODE_SET, set.id(), null)
              .with(AuditField.STATUS, reached)
              .with(AuditField.COUNT, rows);
          return store.endLoad(set.id(), load, reached, rows, bad);
        });
  }

  @Audited(AuditAction.CODE_SET_ACTIVATED)
  public CodeSet activate(UUID id) {
    return transaction.execute(
        status -> {
          CodeSet asked = store.find(id).orElseThrow(Problems::notFound);
          store.lockKind(asked.kind());
          CodeSet set = store.find(id).orElseThrow(Problems::notFound);
          if (set.status() != Status.CHECKED) {
            throw notChecked();
          }
          if (store.wouldSplitAnother(set)) {
            throw refused(
                "days-inside-another",
                "Another list is in use before and after these days. Leave the last day empty.");
          }
          store.giveWayTo(set);
          audit
              .note(AuditSubject.CODE_SET, id, null)
              .with(AuditField.KIND, set.kind())
              .with(AuditField.VERSION, set.version());
          return store.activate(id).orElseThrow(CodeSets::notChecked);
        });
  }

  @NotAudited(because = "it only removes rows that nobody could see")
  public void removeAbandonedLoads() {
    transaction.executeWithoutResult(status -> store.removeAbandonedLoads());
  }

  public CodeSet get(UUID id) {
    return transaction.execute(status -> store.find(id)).orElseThrow(Problems::notFound);
  }

  public Page<CodeSet> page(String cursor, Integer limit) {
    int size = Page.size(limit);
    String after = Page.after(cursor);
    UUID last;
    try {
      last = after.isEmpty() ? null : UUID.fromString(after);
    } catch (IllegalArgumentException wrong) {
      throw Page.wrongCursor();
    }
    return Page.of(
        transaction.execute(status -> store.before(last, size + 1)),
        size,
        set -> set.id().toString());
  }

  private static ErrorResponseException notChecked() {
    return refused("not-checked", "Only a list that was checked can be switched on.");
  }

  private static ErrorResponseException refused(String code, String detail) {
    return Problems.refusal(HttpStatus.CONFLICT, code, detail);
  }
}
