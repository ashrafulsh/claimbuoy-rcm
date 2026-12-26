package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.Address;
import io.claimbuoy.billing.adapter.in.web.generated.Coverage;
import io.claimbuoy.billing.adapter.in.web.generated.CoverageChange;
import io.claimbuoy.billing.adapter.in.web.generated.CoverageContent;
import io.claimbuoy.billing.adapter.in.web.generated.CoverageHead;
import io.claimbuoy.billing.adapter.in.web.generated.EntryState;
import io.claimbuoy.billing.adapter.in.web.generated.EstimateChange;
import io.claimbuoy.billing.adapter.in.web.generated.NewPatient;
import io.claimbuoy.billing.adapter.in.web.generated.Patient;
import io.claimbuoy.billing.adapter.in.web.generated.PatientChange;
import io.claimbuoy.billing.adapter.in.web.generated.PatientCoverages;
import io.claimbuoy.billing.adapter.in.web.generated.PatientDetails;
import io.claimbuoy.billing.adapter.in.web.generated.PatientFound;
import io.claimbuoy.billing.adapter.in.web.generated.PatientHead;
import io.claimbuoy.billing.adapter.in.web.generated.PatientQuestion;
import io.claimbuoy.billing.adapter.in.web.generated.PatientsApi;
import io.claimbuoy.billing.adapter.in.web.generated.PatientsFound;
import io.claimbuoy.billing.adapter.in.web.generated.PersonName;
import io.claimbuoy.billing.adapter.in.web.generated.SexCode;
import io.claimbuoy.billing.adapter.in.web.generated.StatementAddress;
import io.claimbuoy.billing.adapter.in.web.generated.Subscriber;
import io.claimbuoy.billing.application.CoverageRules;
import io.claimbuoy.billing.application.Patients;
import io.claimbuoy.billing.domain.Coverage.Relationship;
import io.claimbuoy.billing.domain.Patient.Details;
import io.claimbuoy.billing.domain.Patient.Name;
import io.claimbuoy.billing.domain.Patient.Sex;
import io.claimbuoy.billing.domain.Patient.Status;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Problems;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PatientController implements PatientsApi {

  private final Patients patients;
  private final io.claimbuoy.billing.application.PatientCoverages coverages;

  PatientController(
      Patients patients, io.claimbuoy.billing.application.PatientCoverages coverages) {
    this.patients = patients;
    this.coverages = coverages;
  }

  @Override
  public ResponseEntity<PatientHead> addPatient(String idempotencyKey, NewPatient wanted) {
    List<CoverageContent> given = wanted.getCoverages();
    Patients.Wanted registration =
        new Patients.Wanted(
            wanted.getPracticeId(),
            details(wanted.getDetails()),
            given == null ? List.of() : given.stream().map(PatientController::coverage).toList(),
            wanted.getAnywayBecause());
    List<Problems.Fault> alike = patients.alike(registration);
    if (!alike.isEmpty()) {
      throw Problems.faults(
          "possible-duplicate",
          "This person may be registered already. Open that record, or write why you create another one.",
          alike);
    }
    io.claimbuoy.billing.domain.Patient added = patients.add(registration);
    return ResponseEntity.status(HttpStatus.CREATED)
        .eTag(EntityTags.of(added.version()))
        .body(head(added));
  }

  @Override
  public ResponseEntity<PatientsFound> lookUpPatients(PatientQuestion asked) {
    return ResponseEntity.ok(
        new PatientsFound(
            patients
                .lookUp(
                    new Patients.Asked(
                        asked.getPracticeId(),
                        asked.getNumber(),
                        asked.getMemberId(),
                        asked.getLastName(),
                        asked.getBirthDate()))
                .stream()
                .map(
                    found ->
                        new PatientFound(
                            found.id(),
                            found.practiceId(),
                            found.practiceCode(),
                            found.number(),
                            found.name().first(),
                            found.name().last(),
                            found.birthYear(),
                            EntryState.valueOf(found.status().name())))
                .toList()));
  }

  @Override
  public ResponseEntity<Patient> getPatient(UUID id) {
    return answer(patients.view(id));
  }

  @Override
  public ResponseEntity<Patient> changePatient(UUID id, PatientChange wanted, String ifMatch) {
    return answer(
        patients.change(id, ifMatch, details(wanted.getDetails()), status(wanted.getStatus())));
  }

  @Override
  public ResponseEntity<Patient> changeEstimate(UUID id, EstimateChange wanted, String ifMatch) {
    return answer(patients.estimate(id, ifMatch, wanted.getAmountCents(), wanted.getDate()));
  }

  @Override
  public ResponseEntity<PatientCoverages> listCoverages(UUID id) {
    io.claimbuoy.billing.application.PatientCoverages.Seen seen = coverages.view(id);
    return ResponseEntity.ok(
        new PatientCoverages(
                seen.coverages().all().stream()
                    .map(
                        coverage ->
                            new Coverage(
                                head(coverage),
                                seen.payerNames().get(coverage.terms().payerId()),
                                content(coverage.terms()),
                                EntryState.valueOf(coverage.status().name())))
                    .toList())
            .firstDayWithoutAnEarlierOne(
                seen.coverages().firstDayWithoutAnEarlierOne().orElse(null))
            .firstByBirthday(
                seen.coverages()
                    .firstByBirthday(seen.today())
                    .map(io.claimbuoy.billing.domain.Coverage::id)
                    .orElse(null)));
  }

  @Override
  public ResponseEntity<CoverageHead> addCoverage(
      UUID id, String idempotencyKey, CoverageContent wanted) {
    return answer(HttpStatus.CREATED, coverages.add(id, coverage(wanted)));
  }

  @Override
  public ResponseEntity<CoverageHead> changeCoverage(
      UUID id, CoverageChange wanted, String ifMatch) {
    return answer(
        HttpStatus.OK,
        coverages.change(id, ifMatch, coverage(wanted.getContent()), status(wanted.getStatus())));
  }

  @Override
  public ResponseEntity<CoverageHead> addNextCoverage(
      UUID id, String idempotencyKey, CoverageContent wanted, String ifMatch) {
    return answer(HttpStatus.CREATED, coverages.replace(id, ifMatch, coverage(wanted)));
  }

  @Override
  public ResponseEntity<StatementAddress> getStatementAddress(UUID id, UUID tenant) {
    Details details = patients.view(id).details();
    Name name = details.guarantor() == null ? details.name() : details.guarantor();
    return ResponseEntity.ok(new StatementAddress(shown(name)).address(shown(details.address())));
  }

  private static ResponseEntity<Patient> answer(io.claimbuoy.billing.domain.Patient patient) {
    Patient shown =
        new Patient(
                head(patient),
                patient.practiceId(),
                patient.practiceCode(),
                shown(patient.details()),
                EntryState.valueOf(patient.status().name()))
            .registeredBecause(patient.registeredBecause());
    if (patient.estimate() != null) {
      shown.estimateCents(patient.estimate().cents()).estimateDate(patient.estimate().on());
    }
    return ResponseEntity.ok().eTag(EntityTags.of(patient.version())).body(shown);
  }

  private static ResponseEntity<CoverageHead> answer(
      HttpStatus status, io.claimbuoy.billing.domain.Coverage coverage) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(coverage.version()))
        .body(head(coverage));
  }

  private static PatientHead head(io.claimbuoy.billing.domain.Patient patient) {
    return new PatientHead(patient.id(), patient.number(), patient.version());
  }

  private static CoverageHead head(io.claimbuoy.billing.domain.Coverage coverage) {
    return new CoverageHead(coverage.id(), coverage.version());
  }

  private static Details details(PatientDetails given) {
    PatientDetails wanted = given == null ? new PatientDetails() : given;
    PersonName guarantor = wanted.getGuarantor();
    return new Details(
        new Name(wanted.getFirstName(), wanted.getLastName()),
        wanted.getBirthDate(),
        sex(wanted.getSex()),
        address(wanted.getAddress()),
        wanted.getPhone(),
        wanted.getEmail(),
        guarantor == null ? null : new Name(guarantor.getFirstName(), guarantor.getLastName()));
  }

  private static CoverageRules.Wanted coverage(CoverageContent wanted) {
    if (wanted == null) {
      return null;
    }
    Subscriber subscriber = wanted.getSubscriber();
    return new CoverageRules.Wanted(
        wanted.getPayerId(),
        wanted.getOrder(),
        wanted.getRelationship() == null
            ? null
            : Relationship.valueOf(wanted.getRelationship().name()),
        wanted.getMemberId(),
        subscriber == null
            ? null
            : new io.claimbuoy.billing.domain.Coverage.Subscriber(
                new Name(subscriber.getFirstName(), subscriber.getLastName()),
                subscriber.getBirthDate(),
                sex(subscriber.getSex())),
        wanted.getFirstDay(),
        wanted.getLastDay());
  }

  private static Sex sex(SexCode code) {
    return code == null ? null : Sex.valueOf(code.name());
  }

  private static Status status(EntryState state) {
    return state == null ? null : Status.valueOf(state.name());
  }

  private static PersonName shown(Name name) {
    return name == null ? null : new PersonName(name.first(), name.last());
  }

  static io.claimbuoy.billing.domain.Patient.Address address(Address given) {
    return given == null
        ? null
        : new io.claimbuoy.billing.domain.Patient.Address(
            given.getLine1(),
            given.getLine2(),
            given.getCity(),
            given.getState(),
            given.getPostalCode());
  }

  static Address shown(io.claimbuoy.billing.domain.Patient.Address address) {
    return address == null
        ? null
        : new Address(address.line1(), address.city(), address.state(), address.postalCode())
            .line2(address.line2());
  }

  private static PatientDetails shown(Details details) {
    return new PatientDetails(
            details.name().first(),
            details.name().last(),
            details.birthDate(),
            SexCode.valueOf(details.sex().name()))
        .address(shown(details.address()))
        .phone(details.phone())
        .email(details.email())
        .guarantor(shown(details.guarantor()));
  }

  private static CoverageContent content(io.claimbuoy.billing.domain.Coverage.Terms terms) {
    CoverageContent content =
        new CoverageContent(
                terms.payerId(),
                terms.order(),
                io.claimbuoy.billing.adapter.in.web.generated.Relationship.valueOf(
                    terms.relationship().name()),
                terms.memberId(),
                terms.effective().first())
            .lastDay(terms.effective().last());
    io.claimbuoy.billing.domain.Coverage.Subscriber subscriber = terms.subscriber();
    return subscriber == null
        ? content
        : content.subscriber(
            new Subscriber(
                subscriber.name().first(),
                subscriber.name().last(),
                subscriber.birthDate(),
                SexCode.valueOf(subscriber.sex().name())));
  }
}
