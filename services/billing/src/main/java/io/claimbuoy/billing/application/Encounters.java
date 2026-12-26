package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.EncounterStore.Content;
import io.claimbuoy.billing.application.EncounterStore.Filter;
import io.claimbuoy.billing.application.EncounterStore.Place;
import io.claimbuoy.billing.application.EncounterStore.Shown;
import io.claimbuoy.billing.domain.AuthTaking;
import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.Fault;
import io.claimbuoy.billing.domain.Encounter.State;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.billing.domain.Provider;
import io.claimbuoy.billing.domain.pricing.PriceList;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditNote;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

public class Encounters {

  public record Visit(UUID practice, UUID patient, UUID parent) {}

  public record Detail(
      Encounter encounter, Patient patient, Provider provider, boolean isVoidAskedByMe) {}

  private final EncounterStore store;
  private final PatientStore patients;
  private final PracticeStore practices;
  private final ProviderStore providers;
  private final FeeScheduleStore schedules;
  private final Codes codes;
  private final EncounterEvents events;
  private final Scrubs scrubs;
  private final ClaimFlow claims;
  private final MeterRegistry metrics;
  private final Audit audit;
  private final Clock clock;

  public Encounters(
      EncounterStore store,
      PatientStore patients,
      PracticeStore practices,
      ProviderStore providers,
      FeeScheduleStore schedules,
      Codes codes,
      EncounterEvents events,
      Scrubs scrubs,
      ClaimFlow claims,
      MeterRegistry metrics,
      Audit audit,
      Clock clock) {
    this.store = store;
    this.patients = patients;
    this.practices = practices;
    this.providers = providers;
    this.schedules = schedules;
    this.codes = codes;
    this.events = events;
    this.scrubs = scrubs;
    this.claims = claims;
    this.metrics = metrics;
    this.audit = audit;
    this.clock = clock;
  }

  @Audited(AuditAction.ENCOUNTER_ADDED)
  @Transactional
  public Encounter add(Visit visit, UUID provider, Charges charges) {
    Patient patient = visit.patient() == null ? null : patients.find(visit.patient()).orElse(null);
    Encounter parent = visit.parent() == null ? null : store.find(visit.parent()).orElse(null);
    Faults faults =
        new Faults()
            .unless(
                patient != null
                    && patient.status() == Patient.Status.ACTIVE
                    && patient.practiceId().equals(visit.practice()),
                "#/patientId",
                "Choose a patient of this practice.")
            .unless(
                visit.parent() == null
                    || parent != null
                        && parent.state() == State.FINALIZED
                        && parent.patientId().equals(visit.patient()),
                "#/parentId",
                "Choose a final visit of this patient.");
    check(faults, visit.practice(), provider, charges.faults(), "#/content");
    UUID added =
        store.add(
            visit.practice(),
            visit.patient(),
            visit.parent(),
            content(visit.practice(), provider, charges));
    Encounter encounter = found(added);
    note(encounter)
        .with(AuditField.PATIENT, encounter.patientId())
        .with(AuditField.SERVICE_DATE, charges.serviceDate().toString())
        .with(AuditField.COUNT, charges.lines().size())
        .with(AuditField.PRICE_CHANGED, encounter.pricesChanged());
    return encounter;
  }

  @Audited(AuditAction.ENCOUNTER_CHANGED)
  @Transactional
  public Encounter save(UUID id, String ifMatch, UUID provider, Charges charges) {
    Encounter known = open(id, ifMatch);
    check(new Faults(), known.practiceId(), provider, charges.faults(), "#");
    if (!store.save(id, known.version(), content(known.practiceId(), provider, charges))) {
      throw EntityTags.stale();
    }
    scrubs.recheck(id);
    Encounter saved = found(id);
    note(saved)
        .changed(
            AuditField.SERVICE_DATE,
            known.charges().serviceDate().toString(),
            charges.serviceDate().toString())
        .changed(AuditField.PROVIDER, known.providerId(), saved.providerId())
        .changed(AuditField.PLACE, known.charges().place(), charges.place())
        .changed(
            AuditField.DIAGNOSES,
            String.join(" ", known.charges().diagnoses()),
            String.join(" ", charges.diagnoses()))
        .changed(AuditField.CODE, codesOf(known), codesOf(saved))
        .changed(AuditField.MODIFIERS, modifiersOf(known), modifiersOf(saved))
        .changed(AuditField.UNITS, unitsOf(known), unitsOf(saved))
        .changed(AuditField.CHARGE, known.charges().cents(), charges.cents())
        .with(AuditField.PRICE_CHANGED, saved.pricesChanged());
    return saved;
  }

  private void check(Faults faults, UUID practice, UUID provider, List<Fault> found, String at) {
    Provider known = provider == null ? null : providers.find(provider).orElse(null);
    faults.unless(
        known != null
            && known.status() == Provider.Status.ACTIVE
            && known.practiceId().equals(practice),
        at + "/providerId",
        "Choose a provider of this practice.");
    found.forEach(fault -> faults.unless(false, at + fault.pointer().substring(1), fault.detail()));
    faults.raise();
  }

  private Content content(UUID practice, UUID provider, Charges charges) {
    Set<String> codes = charges.lines().stream().map(WantedLine::code).collect(Collectors.toSet());
    return content(provider, charges, schedules.prices(practice, charges.serviceDate(), codes));
  }

  static Content content(UUID provider, Charges charges, PriceList prices) {
    return new Content(
        provider,
        charges,
        charges.lines().stream()
            .map(line -> prices.cents(line.code(), line.modifiers(), charges.place(), line.units()))
            .toList());
  }

  @Audited(AuditAction.ENCOUNTER_FINALIZED)
  @Transactional
  public Encounter finish(UUID id, String ifMatch) {
    Encounter known = open(id, ifMatch);
    if (!store.hold(id, known.version())) {
      throw EntityTags.stale();
    }
    Charges charges = known.charges();
    Instant now = clock.instant();
    LocalDate today = LocalDate.ofInstant(now, zone(known.practiceId()));
    Faults faults = new Faults();
    knownCodes(faults, charges);
    check(faults, known.practiceId(), known.providerId(), charges.finalFaults(today), "#");
    List<Coverage> coverages =
        Coverage.on(charges.serviceDate(), patients.coverages(known.patientId()));
    UUID first = coverages.isEmpty() ? null : coverages.getFirst().id();
    AuthTaking taking = first == null ? none(charges) : taking(first, charges);
    if (!store.finish(id, known.version(), first, taking.ofLines(), now)) {
      throw EntityTags.stale();
    }
    store.take(taking.units());
    Encounter done = found(id);
    if (first != null) {
      claims.build(done, coverages.getFirst());
    }
    scrubs.check(id);
    Patient patient = patients.find(done.patientId()).orElseThrow();
    events.finalized(
        done, coverages, patient.estimate() == null ? null : patient.estimate().cents());
    metrics.counter("cb.encounter.finalized").increment();
    metrics
        .summary("cb.charge.lag.days")
        .record(ChronoUnit.DAYS.between(charges.serviceDate(), today));
    note(done)
        .with(AuditField.STATUS, done.state())
        .with(AuditField.COVERAGE, first)
        .with(AuditField.CHARGE, charges.cents())
        .with(AuditField.CODE, codesOf(done));
    return done;
  }

  private void knownCodes(Faults faults, Charges charges) {
    if (charges.serviceDate() == null) {
      return;
    }
    List<String> procedures = charges.lines().stream().map(WantedLine::code).toList();
    Set<String> services = known(CodeSet.Kind.PROCEDURE, procedures, charges.serviceDate());
    Set<String> diagnoses =
        known(CodeSet.Kind.DIAGNOSIS, charges.diagnoses(), charges.serviceDate());
    IntStream.range(0, procedures.size())
        .forEach(
            at ->
                faults.unless(
                    services.contains(procedures.get(at)),
                    "#/lines/" + at + "/code",
                    "This code is not valid on the date of service."));
    IntStream.range(0, charges.diagnoses().size())
        .forEach(
            at ->
                faults.unless(
                    diagnoses.contains(charges.diagnoses().get(at)),
                    "#/diagnoses/" + at,
                    "This code is not valid on the date of service."));
  }

  private Set<String> known(CodeSet.Kind kind, Collection<String> wanted, LocalDate day) {
    return wanted.isEmpty()
        ? Set.of()
        : codes.known(
            kind,
            wanted.stream().distinct().collect(Collectors.toMap(Function.identity(), one -> day)));
  }

  private static AuthTaking none(Charges charges) {
    return new AuthTaking(charges.lines().stream().<UUID>map(line -> null).toList(), Map.of());
  }

  private AuthTaking taking(UUID coverage, Charges charges) {
    List<AuthTaking.Wanted> wanted =
        charges.lines().stream()
            .map(line -> new AuthTaking.Wanted(line.code(), line.units()))
            .toList();
    return AuthTaking.of(
        charges.serviceDate(),
        wanted,
        store.holdAuthorizations(
            coverage,
            wanted.stream().map(AuthTaking.Wanted::code).collect(Collectors.toSet()),
            charges.serviceDate()));
  }

  @Audited(AuditAction.ENCOUNTER_VOIDED)
  @Transactional
  public Encounter makeVoid(UUID id, String ifMatch, String reason) {
    Encounter known = askable(id, ifMatch, reason);
    UUID actor = TenantContext.require().actor();
    boolean alone =
        Encounter.isVoidedByOne(known.finalizedAt(), clock.instant(), zone(known.practiceId()));
    boolean changed =
        alone
            ? store.makeVoid(id, known.version(), reason, actor, null)
            : store.askToVoid(id, known.version(), reason);
    return taken(known, changed);
  }

  @Audited(AuditAction.ENCOUNTER_VOIDED)
  @Transactional
  public Encounter agreeToVoid(UUID id, String ifMatch) {
    Encounter known = agreeable(id, ifMatch);
    boolean changed =
        store.makeVoid(
            id,
            known.version(),
            known.voiding().reason(),
            known.voiding().requestedBy(),
            TenantContext.require().actor());
    return taken(known, changed);
  }

  private Encounter taken(Encounter known, boolean changed) {
    if (!changed) {
      throw EntityTags.stale();
    }
    Encounter now = found(known.id());
    if (now.state() == State.VOIDED) {
      Map<UUID, Integer> units = new HashMap<>();
      IntStream.range(0, now.lines().size())
          .filter(at -> now.lines().get(at).authorizationLine() != null)
          .forEach(
              at ->
                  units.merge(
                      now.lines().get(at).authorizationLine(),
                      now.charges().lines().get(at).units(),
                      Integer::sum));
      store.giveBack(units);
      claims.withdraw(now.id());
      events.voided(now);
    } else {
      claims.requireMayTakeBack(now.id());
    }
    note(now)
        .with(AuditField.STATUS, now.state())
        .with(AuditField.REASON, "given")
        .with(AuditField.CHARGE, now.charges().cents());
    return now;
  }

  @Audited(AuditAction.ENCOUNTER_VIEWED)
  @Transactional(readOnly = true)
  public Detail view(UUID id) {
    Encounter known = found(id);
    note(known);
    return new Detail(
        known,
        patients.find(known.patientId()).orElseThrow(),
        providers.find(known.providerId()).orElseThrow(),
        known.voiding() != null
            && TenantContext.require().actor().equals(known.voiding().requestedBy()));
  }

  @Audited(AuditAction.ENCOUNTERS_LISTED)
  @Transactional(readOnly = true)
  public Page<Shown> page(Filter filter, Integer limit, String cursor) {
    int size = Page.size(limit);
    List<Shown> found = store.page(filter, place(cursor), size + 1, today(filter.practice()));
    audit
        .note(
            filter.patient() == null ? AuditSubject.PRACTICE : AuditSubject.PATIENT,
            Objects.requireNonNullElse(filter.patient(), filter.practice()),
            filter.practice())
        .with(AuditField.FILTERS, filter.tab())
        .with(AuditField.COUNT, Math.min(found.size(), size));
    return Page.of(found, size, one -> one.serviceDate() + " " + one.id());
  }

  private Instant today(UUID practice) {
    Instant now = clock.instant();
    ZoneId zone =
        practices.find(practice).map(known -> ZoneId.of(known.timeZone())).orElse(ZoneOffset.UTC);
    return LocalDate.ofInstant(now, zone).atStartOfDay(zone).toInstant();
  }

  static Place place(String cursor) {
    String after = Page.after(cursor);
    if (after.isEmpty()) {
      return null;
    }
    String[] parts = after.split(" ", 2);
    try {
      LocalDate day = LocalDate.parse(parts[0]);
      if (!Encounter.isInCalendar(day)) {
        throw Page.wrongCursor();
      }
      return new Place(day, UUID.fromString(parts[parts.length - 1]));
    } catch (DateTimeException | IllegalArgumentException wrong) {
      throw Page.wrongCursor();
    }
  }

  private Encounter open(UUID id, String ifMatch) {
    Encounter known = found(id);
    EntityTags.require(ifMatch, known.version());
    if (known.state() != State.OPEN) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "encounter-final",
          "This visit is final. Add a late charge or take it back.");
    }
    return known;
  }

  @Transactional(readOnly = true)
  public void requireMayVoid(UUID id, String ifMatch, String reason) {
    askable(id, ifMatch, reason);
  }

  @Transactional(readOnly = true)
  public void requireMayAgree(UUID id, String ifMatch) {
    agreeable(id, ifMatch);
  }

  private Encounter askable(UUID id, String ifMatch, String reason) {
    Encounter known = last(id, ifMatch);
    new Faults().text(reason, "#/reason", 1, 200).raise();
    if (known.voiding() != null) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "void-asked", "Another person was asked to agree already.");
    }
    return known;
  }

  private Encounter agreeable(UUID id, String ifMatch) {
    Encounter known = last(id, ifMatch);
    if (known.voiding() == null) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "void-not-asked", "Nobody asked to take this visit back.");
    }
    if (TenantContext.require().actor().equals(known.voiding().requestedBy())) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "second-person-needed",
          "Another person must agree, not the one who asked.");
    }
    return known;
  }

  private Encounter last(UUID id, String ifMatch) {
    Encounter known = found(id);
    EntityTags.require(ifMatch, known.version());
    if (known.state() != State.FINALIZED) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "encounter-not-final", "Only a final visit can be taken back.");
    }
    claims.requireMayTakeBack(id);
    return known;
  }

  private Encounter found(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  private ZoneId zone(UUID practice) {
    Practice known = practices.find(practice).orElseThrow();
    return ZoneId.of(known.timeZone());
  }

  private static String codesOf(Encounter encounter) {
    return encounter.charges().lines().stream()
        .map(WantedLine::code)
        .collect(Collectors.joining(" "));
  }

  private static String modifiersOf(Encounter encounter) {
    return encounter.charges().lines().stream()
        .map(line -> String.join("+", line.modifiers()))
        .collect(Collectors.joining(" "));
  }

  private static String unitsOf(Encounter encounter) {
    return encounter.charges().lines().stream()
        .map(line -> line.units().toString())
        .collect(Collectors.joining(" "));
  }

  private AuditNote note(Encounter encounter) {
    return audit.note(AuditSubject.ENCOUNTER, encounter.id(), encounter.practiceId());
  }
}
