package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.CodeSetStore.Found;
import io.claimbuoy.billing.domain.ChargeNote;
import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.pricing.PriceList;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Transactional;

public class EncounterNotes {

  public record Seen(String payer, List<Long> listed, List<ChargeNote> notes) {

    public Seen {
      notes = List.copyOf(notes);
    }
  }

  private static final int DAYS_BACK = 90;
  private static final int MOST_OFTEN = 10;

  private final EncounterStore store;
  private final PatientStore patients;
  private final ProviderStore providers;
  private final PayerStore payers;
  private final PriorAuthStore authorizations;
  private final CodeSetStore codes;
  private final FeeScheduleStore schedules;
  private final Audit audit;
  private final Clock clock;

  public EncounterNotes(
      EncounterStore store,
      PatientStore patients,
      ProviderStore providers,
      PayerStore payers,
      PriorAuthStore authorizations,
      CodeSetStore codes,
      FeeScheduleStore schedules,
      Audit audit,
      Clock clock) {
    this.store = store;
    this.patients = patients;
    this.providers = providers;
    this.payers = payers;
    this.authorizations = authorizations;
    this.codes = codes;
    this.schedules = schedules;
    this.audit = audit;
    this.clock = clock;
  }

  @Audited(AuditAction.ENCOUNTER_VIEWED)
  @Transactional(readOnly = true)
  public Seen of(UUID patient, Charges charges) {
    Faults faults = new Faults().unless(patient != null, "#/patientId", "Choose a patient.");
    charges
        .faults()
        .forEach(
            fault ->
                faults.unless(false, "#/content" + fault.pointer().substring(1), fault.detail()));
    faults.raise();
    Patient known = patients.find(patient).orElseThrow(Problems::notFound);
    audit.note(AuditSubject.PATIENT, known.id(), known.practiceId());
    LocalDate day = charges.serviceDate();
    Set<String> services =
        charges.lines().stream().map(WantedLine::code).collect(Collectors.toSet());
    Coverage first =
        Coverage.on(day, patients.coverages(patient)).stream().findFirst().orElse(null);
    List<String> masks = first == null || services.isEmpty() ? List.of() : masks(first, day);
    UUID payer = first == null ? null : first.terms().payerId();
    return new Seen(
        payer == null ? null : payers.names(Set.of(payer)).get(payer),
        listed(known.practiceId(), charges, services),
        ChargeNote.of(
            charges,
            new ChargeNote.Known(
                codes.described(CodeSet.Kind.PROCEDURE, services, day).keySet(),
                codes
                    .described(CodeSet.Kind.DIAGNOSIS, Set.copyOf(charges.diagnoses()), day)
                    .keySet(),
                codes.unitLimits(services, day),
                codes.pairs(services, day),
                masks,
                masks.isEmpty() ? List.of() : authorizations.granted(first.id(), services))));
  }

  private List<String> masks(Coverage coverage, LocalDate day) {
    return payers.rules(coverage.terms().payerId()).stream()
        .filter(rule -> rule.effective().contains(day))
        .findFirst()
        .map(rule -> rule.terms().authorizations().requiredFor())
        .orElse(List.of());
  }

  private List<Long> listed(UUID practice, Charges charges, Set<String> services) {
    PriceList prices =
        schedules
            .priceList(practice, charges.serviceDate())
            .map(list -> new PriceList(list, schedules.fees(Set.of(list), services)))
            .orElseGet(PriceList::none);
    List<Long> listed = new ArrayList<>();
    charges
        .lines()
        .forEach(
            line ->
                listed.add(
                    prices.cents(line.code(), line.modifiers(), charges.place(), line.units())));
    return listed;
  }

  @NotAudited(because = "codes of a provider name no patient")
  @Transactional(readOnly = true)
  public List<Found> often(UUID provider) {
    providers.find(provider).orElseThrow(Problems::notFound);
    LocalDate today = LocalDate.now(clock);
    List<String> used = store.often(provider, today.minusDays(DAYS_BACK), MOST_OFTEN);
    Map<String, String> described =
        codes.described(CodeSet.Kind.PROCEDURE, Set.copyOf(used), today);
    return used.stream()
        .filter(described::containsKey)
        .map(code -> new Found(code, described.get(code)))
        .toList();
  }
}
