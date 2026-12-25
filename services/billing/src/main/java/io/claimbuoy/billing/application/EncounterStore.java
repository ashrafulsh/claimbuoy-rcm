package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.AuthTaking;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Patient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

public interface EncounterStore {

  enum Tab {
    ALL,
    OPEN,
    FINAL_TODAY,
    VOID_ASKED
  }

  record Filter(Tab tab, UUID practice, UUID patient) {}

  record Place(LocalDate day, UUID id) {}

  record Content(UUID provider, Charges charges, List<Long> listedCents) {
    public Content {
      listedCents = Collections.unmodifiableList(new ArrayList<>(listedCents));
    }

    long pricesChanged() {
      return IntStream.range(0, listedCents.size())
          .filter(
              at ->
                  listedCents.get(at) != null
                      && !listedCents.get(at).equals(charges.lines().get(at).chargeCents()))
          .count();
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

  Set<String> addOnce(List<Wanted> visits);

  Optional<Encounter> find(UUID id);

  boolean save(UUID id, int version, Content content);

  boolean hold(UUID id, int version);

  boolean finish(UUID id, int version, UUID coverage, List<UUID> authorizationLines, Instant now);

  boolean askToVoid(UUID id, int version, String reason);

  boolean makeVoid(UUID id, int version, String reason, UUID asker, UUID approver);

  List<Shown> page(Filter filter, Place after, int most, Instant finalSince);

  List<String> often(UUID provider, LocalDate since, int most);

  List<AuthTaking.Open> holdAuthorizations(UUID coverage, Set<String> codes, LocalDate day);

  void take(Map<UUID, Integer> units);

  void giveBack(Map<UUID, Integer> units);
}
