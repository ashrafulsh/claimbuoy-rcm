package io.claimbuoy.billing.application;

import static io.claimbuoy.billing.application.RowFile.require;

import io.claimbuoy.billing.application.EncounterStore.Known;
import io.claimbuoy.billing.application.EncounterStore.Named;
import io.claimbuoy.billing.application.EncounterStore.Wanted;
import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.billing.domain.pricing.Fee;
import io.claimbuoy.billing.domain.pricing.PriceList;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Transactional;

public class EncounterImports {

  public record Loaded(int rows, int added, int known, int refused, List<BadRow> bad) {}

  private record Line(Set<String> diagnoses, WantedLine content) {}

  private static final class Visit {
    private final Named name;
    private final List<Line> lines = new ArrayList<>();
    private boolean isWrong;

    Visit(Named name) {
      this.name = name;
    }

    Charges charges() {
      List<String> diagnoses =
          lines.stream().flatMap(line -> line.diagnoses().stream()).distinct().toList();
      return new Charges(
          name.day(),
          OFFICE,
          diagnoses,
          lines.stream()
              .map(
                  line ->
                      new WantedLine(
                          line.content().code(),
                          line.content().modifiers(),
                          line.content().units(),
                          line.content().chargeCents(),
                          line.diagnoses().stream()
                              .map(code -> diagnoses.indexOf(code) + 1)
                              .toList()))
              .toList());
    }
  }

  private static final List<String> HEADER =
      List.of(
          "practice",
          "patient_number",
          "provider_npi",
          "service_date",
          "diagnoses",
          "code",
          "modifiers",
          "units",
          "charge");
  private static final int KEY = 4;
  private static final String OFFICE = "11";
  private static final int YEARS_BACK = 3;
  private static final Pattern UNITS = Pattern.compile("[0-9]{1,4}");

  private final EncounterStore store;
  private final FeeScheduleStore schedules;
  private final Audit audit;
  private final Clock clock;

  public EncounterImports(
      EncounterStore store, FeeScheduleStore schedules, Audit audit, Clock clock) {
    this.store = store;
    this.schedules = schedules;
    this.audit = audit;
    this.clock = clock;
  }

  @Audited(AuditAction.ENCOUNTERS_LOADED)
  @Transactional
  public Loaded load(InputStream content) {
    Map<List<String>, Visit> visits = new LinkedHashMap<>();
    List<BadRow> bad = new ArrayList<>();
    SmallFile file = SmallFile.read(content, HEADER, (line, row) -> read(line, row, visits, bad));
    if (file.broken() != null) {
      audit.unchanged();
      return new Loaded(0, 0, 0, 0, List.of(file.broken()));
    }
    List<Wanted> wanted = wanted(right(visits, bad), bad);
    Set<String> added = wanted.isEmpty() ? Set.of() : store.addOnce(wanted);
    audit
        .note(AuditSubject.ENCOUNTER, null, null)
        .with(AuditField.COUNT, added.size())
        .with(
            AuditField.PRICE_CHANGED,
            wanted.stream()
                .filter(visit -> added.contains(visit.reference()))
                .mapToLong(visit -> visit.content().pricesChanged())
                .sum());
    return new Loaded(
        file.rows(),
        added.size(),
        wanted.size() - added.size(),
        visits.size() - wanted.size(),
        bad.stream()
            .sorted(Comparator.comparing(BadRow::line))
            .limit(RowFile.MOST_BAD_ROWS)
            .toList());
  }

  private void read(
      long line, List<String> row, Map<List<String>, Visit> visits, List<BadRow> bad) {
    LocalDate day = row.size() < KEY ? null : day(row.get(KEY - 1));
    Visit visit =
        visits.computeIfAbsent(
            List.copyOf(row.subList(0, Math.min(KEY, row.size()))),
            key ->
                new Visit(
                    day == null ? null : new Named(line, key.get(0), key.get(1), key.get(2), day)));
    try {
      require(row.size() == HEADER.size(), "", "This line needs " + HEADER.size() + " columns.");
      require(day != null, "", "Write a day like 2026-07-31, from 3 years ago until today.");
      require(
          row.stream().noneMatch(cell -> cell.indexOf('\0') >= 0),
          "",
          "This line holds a sign that no text has. Save the file as plain CSV.");
      visit.lines.add(line(row));
    } catch (RowFile.Wrong wrong) {
      visit.isWrong = true;
      bad.add(new BadRow(line, wrong.getMessage()));
    }
  }

  private static Line line(List<String> row) {
    Line line =
        new Line(
            new LinkedHashSet<>(words(row.get(4))),
            new WantedLine(
                row.get(5),
                words(row.get(6)),
                Integer.valueOf(
                    require(
                        UNITS.matcher(row.get(7)).matches(),
                        row.get(7),
                        "units is a whole number from 1 to 9999.")),
                FeeFile.cents(row.get(8)),
                List.of()));
    require(
        line.diagnoses().size() <= Encounter.MOST_POINTERS,
        "",
        "A row has at most 4 diagnoses. The visit gets those of all its rows.");
    new Charges(LocalDate.EPOCH, OFFICE, List.copyOf(line.diagnoses()), List.of(line.content()))
        .faults().stream().findFirst().ifPresent(fault -> require(false, "", fault.detail()));
    return line;
  }

  private static List<String> words(String text) {
    return text.isBlank() ? List.of() : List.of(text.strip().split(" +"));
  }

  private LocalDate day(String text) {
    try {
      LocalDate day = LocalDate.parse(text);
      LocalDate today = LocalDate.now(clock);
      return day.isAfter(today) || day.isBefore(today.minusYears(YEARS_BACK)) ? null : day;
    } catch (DateTimeParseException wrong) {
      return null;
    }
  }

  private static Map<Long, Visit> right(Map<List<String>, Visit> visits, List<BadRow> bad) {
    Map<Long, Visit> right = new LinkedHashMap<>();
    for (Visit visit : visits.values()) {
      if (visit.isWrong) {
        continue;
      }
      visit.charges().faults().stream()
          .findFirst()
          .ifPresentOrElse(
              fault -> bad.add(new BadRow(visit.name.line(), fault.detail())),
              () -> right.put(visit.name.line(), visit));
    }
    return right;
  }

  private List<Wanted> wanted(Map<Long, Visit> visits, List<BadRow> bad) {
    if (visits.isEmpty()) {
      return List.of();
    }
    List<Known> found =
        store.known(visits.values().stream().map(visit -> visit.name).toList()).stream()
            .filter(known -> isWhole(known, bad))
            .toList();
    Map<UUID, Map<String, List<Fee>>> prices = prices(found, visits);
    return found.stream()
        .map(
            known -> {
              Charges charges = visits.get(known.line()).charges();
              Map<String, List<Fee>> listed =
                  known.prices() == null ? Map.of() : prices.getOrDefault(known.prices(), Map.of());
              PriceList list =
                  new PriceList(
                      known.prices(),
                      charges.lines().stream()
                          .map(WantedLine::code)
                          .distinct()
                          .flatMap(code -> listed.getOrDefault(code, List.of()).stream())
                          .toList());
              return new Wanted(
                  known.practice(),
                  known.patient(),
                  charges.serviceDate()
                      + " "
                      + visits.get(known.line()).name.npi()
                      + " "
                      + known.patient(),
                  Encounters.content(known.provider(), charges, list));
            })
        .sorted(Comparator.comparing(Wanted::reference))
        .toList();
  }

  private static boolean isWhole(Known known, List<BadRow> bad) {
    String missing = null;
    if (known.practice() == null) {
      missing = "No open practice has this code.";
    } else if (known.patient() == null) {
      missing = "No patient has this number.";
    } else if (known.provider() == null) {
      missing = "No provider of this practice has this NPI.";
    }
    if (missing != null) {
      bad.add(new BadRow(known.line(), missing));
    }
    return missing == null;
  }

  private Map<UUID, Map<String, List<Fee>>> prices(List<Known> found, Map<Long, Visit> visits) {
    Set<UUID> lists =
        found.stream().map(Known::prices).filter(Objects::nonNull).collect(Collectors.toSet());
    Set<String> codes =
        found.stream()
            .flatMap(known -> visits.get(known.line()).lines.stream())
            .map(line -> line.content().code())
            .collect(Collectors.toSet());
    return lists.isEmpty()
        ? Map.of()
        : schedules.fees(lists, codes).stream()
            .collect(Collectors.groupingBy(Fee::schedule, Collectors.groupingBy(Fee::code)));
  }
}
