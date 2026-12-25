package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Patient;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PatientStore {

  record Found(
      UUID id,
      UUID practiceId,
      String practiceCode,
      String number,
      Patient.Name name,
      int birthYear,
      Patient.Status status) {}

  List<Found> same(
      UUID practice, String lastName, LocalDate birthDate, List<Coverage.Terms> coverages);

  Patient add(UUID practice, Patient.Details details, String because);

  Optional<Patient> find(UUID id);

  Patient save(Patient patient);

  List<Found> byNumber(UUID practice, String number);

  List<Found> byMember(UUID practice, String memberId);

  List<Found> byNameAndBirth(UUID practice, String lastName, LocalDate birthDate);

  List<Coverage> coverages(UUID patient);

  Optional<Coverage> coverage(UUID id);

  List<Coverage> addCoverages(Patient patient, List<Coverage.Terms> wanted);

  Coverage save(Coverage coverage);

  List<List<UUID>> equal();
}
