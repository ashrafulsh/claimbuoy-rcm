package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.FeeRow;
import io.claimbuoy.billing.domain.FeeSchedule;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.transaction.support.TransactionTemplate;

public class FeeSchedules {

  private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9._-]{1,30}");

  private static final int MOST_FEES_OF_A_CODE = 200;

  private final FeeScheduleStore store;
  private final PayerStore payers;
  private final PracticeStore practices;
  private final Audit audit;
  private final FileLoad loads;
  private final TransactionTemplate transaction;

  public FeeSchedules(
      FeeScheduleStore store,
      PayerStore payers,
      PracticeStore practices,
      Audit audit,
      FileLoad loads,
      TransactionTemplate transaction) {
    this.store = store;
    this.payers = payers;
    this.practices = practices;
    this.audit = audit;
    this.loads = loads;
    this.transaction = transaction;
  }

  @Audited(AuditAction.FEE_SCHEDULE_ADDED)
  public FeeSchedule add(
      UUID payer, UUID practice, String said, String version, LocalDate first, LocalDate last) {
    String name = practice == null ? said : FeeSchedule.PRICE_LIST;
    return transaction.execute(
        status -> {
          new Faults()
              .unless(
                  practice == null
                      ? payer != null && payers.find(payer).isPresent()
                      : payer == null,
                  "#/payerId",
                  "Choose a payer from the list, or a practice for its own prices.")
              .unless(
                  practice == null || practices.find(practice).isPresent(),
                  "#/practiceId",
                  "Choose a practice from the list.")
              .text(name, "#/name", 1, 60)
              .matches(
                  version,
                  VERSION,
                  "#/version",
                  "Write 1 to 30 letters, digits, dots, dashes or underscores.")
              .days(first, last)
              .raise();
          FeeSchedule added = store.add(payer, practice, name, version, new Days(first, last));
          audit
              .note(AuditSubject.FEE_SCHEDULE, added.id(), practice)
              .with(AuditField.PAYER, payer)
              .with(AuditField.NAME, name)
              .with(AuditField.VERSION, version);
          return added;
        });
  }

  @Audited(AuditAction.FEE_SCHEDULE_LOADED)
  public FeeSchedule load(UUID id, InputStream content) {
    get(id);
    return loads.run(
        FeeFile.of(content),
        new FileLoad.Target<FeeRow, FeeSchedule>() {
          @Override
          public boolean begin(UUID load) {
            audit
                .note(AuditSubject.FEE_SCHEDULE, id, null)
                .with(AuditField.STATUS, FeeSchedule.Status.UPLOADED);
            return store.beginLoad(id, load);
          }

          @Override
          public void clear(UUID load) {
            store.clear(id, load);
          }

          @Override
          public List<BadRow> store(UUID load, List<FeeRow> slice) {
            return store.store(id, load, slice);
          }

          @Override
          public List<BadRow> overlaps() {
            return store.crowded(id, MOST_FEES_OF_A_CODE);
          }

          @Override
          public FeeSchedule end(UUID load, boolean right, long rows, List<BadRow> bad) {
            FeeSchedule.Status reached =
                right ? FeeSchedule.Status.CHECKED : FeeSchedule.Status.REFUSED;
            audit
                .note(AuditSubject.FEE_SCHEDULE, id, null)
                .with(AuditField.STATUS, reached)
                .with(AuditField.COUNT, rows);
            return store.endLoad(id, load, reached, rows, bad);
          }

          @Override
          public void abandon(UUID load) {
            store.abandonLoad(id, load);
          }
        });
  }

  @NotAudited(because = "it only removes rows that nobody could see")
  public void removeAbandonedLoads() {
    transaction.executeWithoutResult(status -> store.removeAbandonedLoads());
  }

  public FeeSchedule get(UUID id) {
    return transaction.execute(status -> store.find(id)).orElseThrow(Problems::notFound);
  }

  public Page<FeeSchedule> page(UUID payer, String cursor, Integer limit) {
    int size = Page.size(limit);
    UUID last = Page.afterId(cursor);
    return Page.of(
        transaction.execute(status -> store.before(payer, last, size + 1)),
        size,
        schedule -> schedule.id().toString());
  }
}
