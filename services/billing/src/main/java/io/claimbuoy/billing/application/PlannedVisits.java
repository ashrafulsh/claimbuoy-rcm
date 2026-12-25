package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.EligibilityStore.Night;
import io.claimbuoy.billing.application.PlannedVisitStore.Place;
import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.EligibilityCheck;
import io.claimbuoy.billing.domain.PlannedVisit;
import io.claimbuoy.billing.domain.PlannedVisit.Row;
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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

public class PlannedVisits {

  public record Loaded(int rows, int planned, int known, int refused, List<BadRow> bad) {
    static Loaded nothing(BadRow why) {
      return new Loaded(0, 0, 0, 0, List.of(why));
    }
  }

  static final int MOST_ROWS = 5_000;

  private static final List<String> HEADER = List.of("practice", "patient_number", "visit_date");
  private static final long MOST_BYTES = 1024 * 1024;
  private static final int NIGHT = 1;
  private static final int DAYS_KEPT = 30;
  private static final String DAY = "Choose a day from today to one year from now.";

  private final PlannedVisitStore store;
  private final EligibilityStore checks;
  private final PatientStore patients;
  private final PracticeStore practices;
  private final PayerDesk desk;
  private final Audit audit;
  private final Clock clock;
  private final int mostOfOnePayer;

  public PlannedVisits(
      PlannedVisitStore store,
      EligibilityStore checks,
      PatientStore patients,
      PracticeStore practices,
      PayerDesk desk,
      Audit audit,
      Clock clock,
      int mostOfOnePayer) {
    this.store = store;
    this.checks = checks;
    this.patients = patients;
    this.practices = practices;
    this.desk = desk;
    this.audit = audit;
    this.clock = clock;
    this.mostOfOnePayer = mostOfOnePayer;
  }

  @Audited(AuditAction.VISIT_PLANNED)
  @Transactional
  public UUID add(UUID coverage, LocalDate day) {
    new Faults()
        .unless(coverage != null, "#/coverageId", "Choose a coverage.")
        .unless(isPlannable(day), "#/visitDate", DAY)
        .raise();
    Coverage known = patients.coverage(coverage).orElseThrow(Problems::notFound);
    new Faults()
        .unless(known.covers(day), "#/visitDate", "This coverage is not valid on this day.")
        .raise();
    UUID added = store.add(known, day);
    audit
        .note(AuditSubject.PLANNED_VISIT, added, known.practiceId())
        .with(AuditField.PATIENT, known.patientId())
        .with(AuditField.SERVICE_DATE, day.toString());
    return added;
  }

  @Audited(AuditAction.VISIT_REMOVED)
  @Transactional
  public void remove(UUID id) {
    UUID practice = store.remove(id).orElseThrow(Problems::notFound);
    audit.note(AuditSubject.PLANNED_VISIT, id, practice);
  }

  @Audited(AuditAction.VISITS_VIEWED)
  @Transactional(readOnly = true)
  public Page<PlannedVisit> on(UUID practice, LocalDate day, Integer limit, String cursor) {
    int size = Page.size(limit);
    List<PlannedVisit> found = store.on(practice, day, place(cursor), size + 1);
    audit
        .note(AuditSubject.PRACTICE, practice, practice)
        .with(AuditField.SERVICE_DATE, day.toString())
        .with(AuditField.COUNT, Math.min(found.size(), size));
    return Page.of(
        found, size, visit -> visit.place() + " " + visit.patientNumber() + " " + visit.id());
  }

  private static Place place(String cursor) {
    String after = Page.after(cursor);
    if (after.isEmpty()) {
      return null;
    }
    String[] parts = after.split(" ", 3);
    try {
      return new Place(Integer.parseInt(parts[0]), parts[1], UUID.fromString(parts[2]));
    } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException wrong) {
      throw Page.wrongCursor();
    }
  }

  @Audited(AuditAction.VISITS_LOADED)
  @Transactional
  public Loaded load(InputStream content) {
    CsvFile file = new CsvFile(content, MOST_BYTES);
    List<Row> right = new ArrayList<>();
    List<BadRow> bad = new ArrayList<>();
    int rows = 0;
    try {
      if (!HEADER.equals(file.row())) {
        audit.unchanged();
        return Loaded.nothing(
            new BadRow(1L, "The first line has to be " + String.join(",", HEADER) + "."));
      }
      for (List<String> row = file.row(); row != null; row = file.row()) {
        if (++rows > MOST_ROWS) {
          audit.unchanged();
          return Loaded.nothing(
              new BadRow(file.line(), "A file has at most 5,000 rows. Nothing was planned."));
        }
        read(file.line(), row, right, bad);
      }
    } catch (CsvFile.Unreadable broken) {
      audit.unchanged();
      return Loaded.nothing(
          new BadRow(broken.line(), broken.getMessage() + " Nothing was planned."));
    }
    PlannedVisit.Loaded loaded = store.load(right);
    bad.addAll(loaded.bad());
    audit.note(AuditSubject.PLANNED_VISIT, null, null).with(AuditField.COUNT, loaded.planned());
    return new Loaded(
        rows,
        loaded.planned(),
        rows - loaded.planned() - bad.size(),
        bad.size(),
        bad.stream()
            .sorted(Comparator.comparing(BadRow::line))
            .limit(RowFile.MOST_BAD_ROWS)
            .toList());
  }

  @NotAudited(because = "no person asks at night, and the checks themselves are the record")
  @Transactional
  public int beginNight() {
    Instant now = clock.instant();
    List<Night> due =
        practices.open().stream()
            .map(
                practice -> {
                  ZonedDateTime local = now.atZone(ZoneId.of(practice.timeZone()));
                  return isTheHour(local) ? new Night(practice.id(), local.toLocalDate()) : null;
                })
            .filter(Objects::nonNull)
            .toList();
    if (due.isEmpty()) {
      return 0;
    }
    store.removeBefore(LocalDate.now(clock).minusDays(DAYS_KEPT));
    List<EligibilityCheck> begun =
        checks.beginNight(due, EligibilityChecks.GENERAL, mostOfOnePayer, now);
    desk.askLater(begun);
    return begun.size();
  }

  private static boolean isTheHour(ZonedDateTime local) {
    ZonedDateTime night = local.toLocalDate().atTime(NIGHT, 0).atZone(local.getZone());
    return !local.isBefore(night) && local.isBefore(night.plusHours(1));
  }

  private void read(long line, List<String> row, List<Row> right, List<BadRow> bad) {
    if (row.size() != HEADER.size()) {
      bad.add(new BadRow(line, "This line needs " + HEADER.size() + " columns."));
      return;
    }
    LocalDate day = day(row.getLast());
    if (isPlannable(day)) {
      right.add(new Row(line, row.get(0), row.get(1), day));
    } else {
      bad.add(new BadRow(line, "Write a day like 2026-07-31, from today to one year from now."));
    }
  }

  private boolean isPlannable(LocalDate day) {
    LocalDate today = LocalDate.now(clock);
    return day != null && !day.isBefore(today.minusDays(1)) && day.isBefore(today.plusYears(1));
  }

  private static LocalDate day(String text) {
    try {
      return LocalDate.parse(text);
    } catch (DateTimeParseException wrong) {
      return null;
    }
  }
}
