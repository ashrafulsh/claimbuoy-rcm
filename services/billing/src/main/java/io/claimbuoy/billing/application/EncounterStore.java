package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.AuthTaking;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Patient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface EncounterStore {

  enum Tab {
    ALL,
    OPEN,
    FINAL_TODAY,
    VOID_ASKED
  }

  record Filter(Tab tab, UUID practice, UUID patient) {}

  record Place(LocalDate day, UUID id) {}

  record Content(UUID provider, Charges charges, List<Boolean> changedPrices) {
    public Content {
      changedPrices = List.copyOf(changedPrices);
    }
  }

  record Named(long line, String practice, String patient, String npi, LocalDate day) {}

  record Known(long line, UUID practice, UUID patient, UUID provider, UUID prices) {}

  record Wanted(UUID practice, UUID patient, String reference, Content content) {}

  record Shown(
      UUID id,
      LocalDate serviceDate,
      Encounter.State state,
      boolean isVoidAsked,
      UUID patientId,
      String patientNumber,
      Patient.Name patient,
      Patient.Name provider,
      int lines,
      long cents) {}

  UUID add(UUID practice, UUID patient, UUID parent, Content content);

  List<Known> known(List<Named> names);

  int addOnce(List<Wanted> visits);

  Optional<Encounter> find(UUID id);

  boolean save(UUID id, int version, Content content);

  boolean finish(UUID id, int version, UUID coverage, List<UUID> authorizationLines, Instant now);

  boolean askToVoid(UUID id, int version, String reason);

  boolean makeVoid(UUID id, int version, String reason, UUID asker, UUID approver);

  List<Shown> page(Filter filter, Place after, int most, Instant now);

  List<String> often(UUID provider, LocalDate since, int most);

  List<AuthTaking.Open> holdAuthorizations(UUID coverage, Set<String> codes, LocalDate day);

  void take(Map<UUID, Integer> units);

  void giveBack(Map<UUID, Integer> units);
}
