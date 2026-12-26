package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.JournalStore.Posting;
import io.claimbuoy.ledger.domain.ChargedVisit;
import io.claimbuoy.ledger.domain.ChargedVisit.ChargedLine;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.messaging.MessageRefused;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class Charges {

  public record Finalized(
      UUID encounter,
      UUID practice,
      UUID patient,
      UUID payer,
      LocalDate serviceDate,
      List<ChargedLine> lines,
      Instant at) {

    private boolean isFree() {
      return lines.stream().allMatch(line -> line.cents() == 0);
    }
  }

  public record Voided(UUID encounter, UUID practice, Instant at) {}

  private static final String AN_EVENT =
      "An event of another service. The journal keeps the entry that it made.";

  private final Journal journal;
  private final JournalStore store;
  private final PracticeDays practices;
  private final PatientAccountStore accounts;

  public Charges(
      Journal journal, JournalStore store, PracticeDays practices, PatientAccountStore accounts) {
    this.journal = journal;
    this.store = store;
    this.practices = practices;
    this.accounts = accounts;
  }

  @NotAudited(because = AN_EVENT)
  @Transactional(propagation = Propagation.MANDATORY)
  public void post(List<Finalized> visits) {
    List<Finalized> charged = visits.stream().filter(visit -> !visit.isFree()).toList();
    if (charged.isEmpty()) {
      return;
    }
    Map<UUID, ZoneId> zones =
        practices.zones(charged.stream().map(Finalized::practice).collect(Collectors.toSet()));
    Set<UUID> payingThemselves =
        charged.stream()
            .filter(visit -> visit.payer() == null)
            .map(Finalized::patient)
            .collect(Collectors.toSet());
    Map<UUID, UUID> owners =
        payingThemselves.isEmpty() ? Map.of() : accounts.idsOf(payingThemselves);
    journal.post(charged.stream().map(visit -> entry(visit, zones, owners)).toList());
  }

  private static JournalEntry entry(
      Finalized visit, Map<UUID, ZoneId> zones, Map<UUID, UUID> owners) {
    UUID account = visit.payer() == null ? known(owners, visit.patient()) : null;
    return new ChargedVisit(
            visit.encounter(),
            visit.practice(),
            visit.payer(),
            account,
            visit.serviceDate(),
            visit.lines())
        .entry(LocalDate.ofInstant(visit.at(), known(zones, visit.practice())));
  }

  @NotAudited(because = AN_EVENT)
  @Transactional(propagation = Propagation.MANDATORY)
  public void takeBack(List<Voided> visits) {
    if (visits.isEmpty()) {
      return;
    }
    Set<UUID> encounters = visits.stream().map(Voided::encounter).collect(Collectors.toSet());
    Map<UUID, Posting> charges =
        store.entriesOf(SourceType.ENCOUNTER, EntryKind.CHARGE, encounters);
    if (!charges.keySet().containsAll(encounters)) {
      throw new MessageRefused("The journal has no charge of this visit.");
    }
    Set<UUID> owners = visits.stream().map(Voided::practice).collect(Collectors.toSet());
    Map<UUID, ZoneId> zones = practices.zones(owners);
    store.holdPractices(owners);
    if (!store.standing(encounters).isEmpty()) {
      throw new MessageRefused("Money stands on this visit. Take it back first.");
    }
    journal.post(
        visits.stream()
            .map(
                visit ->
                    charges
                        .get(visit.encounter())
                        .entry()
                        .mirror(
                            charges.get(visit.encounter()).id(),
                            EntryKind.CHARGE_VOID,
                            LocalDate.ofInstant(visit.at(), known(zones, visit.practice()))))
            .toList());
  }

  @Transactional(readOnly = true)
  public Optional<Set<EntryKind>> standing(UUID encounter) {
    return Optional.ofNullable(store.standing(List.of(encounter)).get(encounter));
  }

  private static <T> T known(Map<UUID, T> rows, UUID id) {
    T row = rows.get(id);
    if (row == null) {
      throw new IllegalStateException("The practice or the patient has not arrived yet.");
    }
    return row;
  }
}
