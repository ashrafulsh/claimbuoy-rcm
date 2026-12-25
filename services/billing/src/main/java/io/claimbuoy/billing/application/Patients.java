package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.PatientStore.Found;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.Patient.Address;
import io.claimbuoy.billing.domain.Patient.Details;
import io.claimbuoy.billing.domain.Patient.Estimate;
import io.claimbuoy.billing.domain.Patient.Name;
import io.claimbuoy.billing.domain.Patient.Status;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditNote;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Problems;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.transaction.annotation.Transactional;

public class Patients {

  public record Wanted(
      UUID practice, Details details, List<CoverageRules.Wanted> coverages, String anywayBecause) {}

  public record Asked(
      UUID practice, String number, String memberId, String lastName, LocalDate birthDate) {}

  public static final long MOST_CENTS = 9_999_999_999L;

  private static final Pattern NUMBER = Pattern.compile("P[0-9]{8}");
  private static final Pattern STATE = Pattern.compile("[A-Z]{2}");
  private static final Pattern POSTAL_CODE = Pattern.compile("[0-9]{5}([0-9]{4})?");
  private static final Pattern PHONE = Pattern.compile("[0-9]{10}");
  private static final Pattern EMAIL = Pattern.compile("[^\\s@]{1,64}@[^\\s@]{1,100}");

  private final PatientStore store;
  private final PracticeStore practices;
  private final CoverageRules rules;
  private final PatientEvents events;
  private final Audit audit;
  private final Runnable warned;

  public Patients(
      PatientStore store,
      PracticeStore practices,
      CoverageRules rules,
      PatientEvents events,
      Audit audit,
      Runnable warned) {
    this.store = store;
    this.practices = practices;
    this.rules = rules;
    this.events = events;
    this.audit = audit;
    this.warned = warned;
  }

  @Audited(AuditAction.PATIENT_LOOKED_UP)
  @Transactional(readOnly = true)
  public List<Problems.Fault> alike(Wanted wanted) {
    List<Coverage.Terms> terms = checked(wanted);
    List<Found> found =
        wanted.anywayBecause() == null
            ? store.same(
                wanted.practice(),
                wanted.details().name().last(),
                wanted.details().birthDate(),
                terms)
            : List.of();
    if (found.isEmpty()) {
      audit.unchanged();
      return List.of();
    }
    warned.run();
    audit
        .shown(AuditSubject.PATIENT, null, wanted.practice())
        .with(AuditField.KIND, "registration")
        .with(AuditField.COUNT, found.size());
    return found.stream()
        .map(
            one ->
                new Problems.Fault(
                    "#/anywayBecause",
                    "%s, %s born %d."
                        .formatted(one.number(), one.name().initials(), one.birthYear())))
        .toList();
  }

  @Audited(AuditAction.PATIENT_ADDED)
  @Transactional
  public Patient add(Wanted wanted) {
    List<Coverage.Terms> terms = checked(wanted);
    Patient added = store.add(wanted.practice(), wanted.details(), wanted.anywayBecause());
    List<Coverage> coverages = store.addCoverages(added, terms);
    note(added)
        .with(AuditField.NUMBER, added.number())
        .with(AuditField.COUNT, coverages.size())
        .with(AuditField.REASON, wanted.anywayBecause() == null ? null : "given");
    events.changed(added);
    events.changed(coverages);
    return added;
  }

  @Audited(AuditAction.PATIENT_CHANGED)
  @Transactional
  public Patient change(UUID id, String ifMatch, Details wanted, Status status) {
    Patient known = asRead(id, ifMatch);
    Faults faults = new Faults();
    check(faults, wanted);
    faults.unless(status != null, "#/status", "Choose a state.").raise();
    Details old = known.details();
    note(known)
        .changed(AuditField.PERSON_NAME, old.name(), wanted.name())
        .changed(AuditField.BIRTH_DATE, old.birthDate(), wanted.birthDate())
        .changed(AuditField.SEX, old.sex(), wanted.sex())
        .changed(AuditField.ADDRESS, old.address(), wanted.address())
        .changed(AuditField.PHONE, old.phone(), wanted.phone())
        .changed(AuditField.EMAIL, old.email(), wanted.email())
        .changed(AuditField.GUARANTOR, old.guarantor(), wanted.guarantor())
        .changed(AuditField.STATUS, known.status(), status);
    return announced(known, wanted, known.estimate(), status);
  }

  @Audited(AuditAction.PATIENT_ESTIMATE_CHANGED)
  @Transactional
  public Patient estimate(UUID id, String ifMatch, Long cents, LocalDate on) {
    Patient known = asRead(id, ifMatch);
    boolean empty = cents == null && on == null;
    new Faults()
        .unless(
            empty || (cents != null && cents >= 1 && cents <= MOST_CENTS),
            "#/amountCents",
            "Write an amount from 0.01 to 99999999.99, or leave both fields empty.")
        .unless(
            empty || (on != null && on.getYear() >= 1990 && on.getYear() <= 2199),
            "#/date",
            "Choose the day of the estimate, or leave both fields empty.")
        .raise();
    Estimate old = known.estimate();
    note(known)
        .changed(AuditField.ESTIMATE, old == null ? null : old.cents(), cents)
        .changed(
            AuditField.ESTIMATE_DATE,
            old == null ? null : old.on().toString(),
            on == null ? null : on.toString());
    return announced(
        known, known.details(), empty ? null : new Estimate(cents, on), known.status());
  }

  @Audited(AuditAction.PATIENT_VIEWED)
  @Transactional(readOnly = true)
  public Patient view(UUID id) {
    Patient patient = get(id);
    note(patient);
    return patient;
  }

  @Audited(AuditAction.PATIENT_LOOKED_UP)
  @Transactional(readOnly = true)
  public List<Found> lookUp(Asked asked) {
    boolean byNumber = asked.number() != null;
    boolean byMember = asked.memberId() != null;
    boolean byName = asked.lastName() != null || asked.birthDate() != null;
    new Faults()
        .unless(
            Stream.of(byNumber, byMember, byName).filter(Boolean::booleanValue).count() == 1,
            "#",
            "Search by the number, by the member id, or by last name and birth date.")
        .raise();
    List<Found> found;
    if (byNumber) {
      new Faults()
          .matches(asked.number(), NUMBER, "#/number", "Write P and 8 digits, such as P00000012.")
          .raise();
      found = store.byNumber(asked.practice(), asked.number());
    } else if (byMember) {
      rules.memberId(new Faults(), asked.memberId(), "#/memberId").raise();
      found = store.byMember(asked.practice(), asked.memberId());
    } else {
      new Faults()
          .unless(CoverageRules.isName(asked.lastName()), "#/lastName", CoverageRules.NAME)
          .unless(rules.isBirthDate(asked.birthDate()), "#/birthDate", CoverageRules.BIRTH_DATE)
          .raise();
      found = store.byNameAndBirth(asked.practice(), asked.lastName(), asked.birthDate());
    }
    audit
        .note(AuditSubject.PATIENT, null, asked.practice())
        .with(AuditField.KIND, byNumber ? "number" : byMember ? "member id" : "name")
        .with(AuditField.COUNT, found.size());
    return found;
  }

  @NotAudited(because = "it only counts, and nobody sees a name")
  @Transactional(readOnly = true)
  public List<List<UUID>> equal() {
    return store.equal();
  }

  private List<Coverage.Terms> checked(Wanted wanted) {
    Faults faults =
        new Faults()
            .unless(
                wanted.practice() != null && practices.find(wanted.practice()).isPresent(),
                "#/practiceId",
                "Choose a practice from the list.");
    check(faults, wanted.details());
    rules.check(faults, wanted.coverages());
    if (wanted.anywayBecause() != null) {
      faults.text(wanted.anywayBecause(), "#/anywayBecause", 3, 200);
    }
    faults.raise();
    return wanted.coverages().stream().map(CoverageRules.Wanted::terms).toList();
  }

  private Patient announced(Patient known, Details details, Estimate estimate, Status status) {
    Patient saved =
        store.save(
            new Patient(
                known.id(),
                known.practiceId(),
                known.practiceCode(),
                known.number(),
                details,
                estimate,
                status,
                known.registeredBecause(),
                known.version()));
    events.changed(saved);
    return saved;
  }

  private Patient asRead(UUID id, String ifMatch) {
    Patient known = get(id);
    EntityTags.require(ifMatch, known.version());
    return known;
  }

  private Patient get(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  private AuditNote note(Patient patient) {
    return audit.note(AuditSubject.PATIENT, patient.id(), patient.practiceId());
  }

  private void check(Faults faults, Details wanted) {
    Name guarantor = wanted.guarantor();
    rules
        .person(faults, wanted.name(), wanted.birthDate(), wanted.sex(), "#/details")
        .unless(
            wanted.phone() == null || PHONE.matcher(wanted.phone()).matches(),
            "#/details/phone",
            "Write 10 digits, or leave it empty.")
        .unless(
            wanted.email() == null || EMAIL.matcher(wanted.email()).matches(),
            "#/details/email",
            "Write an e-mail address, or leave it empty.")
        .unless(
            guarantor == null || CoverageRules.isName(guarantor.first()),
            "#/details/guarantor/firstName",
            CoverageRules.NAME)
        .unless(
            guarantor == null || CoverageRules.isName(guarantor.last()),
            "#/details/guarantor/lastName",
            CoverageRules.NAME);
    Address address = wanted.address();
    if (address != null) {
      faults.text(address.line1(), "#/details/address/line1", 1, 55);
      if (address.line2() != null) {
        faults.text(address.line2(), "#/details/address/line2", 1, 55);
      }
      faults
          .text(address.city(), "#/details/address/city", 1, 30)
          .matches(address.state(), STATE, "#/details/address/state", "Write 2 capital letters.")
          .matches(
              address.postalCode(),
              POSTAL_CODE,
              "#/details/address/postalCode",
              "Write 5 or 9 digits.");
    }
  }
}
