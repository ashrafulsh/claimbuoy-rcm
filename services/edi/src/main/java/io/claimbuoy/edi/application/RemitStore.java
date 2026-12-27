package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.RemitCheck.Original;
import io.claimbuoy.edi.application.RemitItems.SetKey;
import io.claimbuoy.edi.domain.RemitIssue;
import io.claimbuoy.edi.domain.Remittance;
import io.claimbuoy.edi.domain.Remittance.State;
import io.claimbuoy.edi.domain.RemittanceClaim;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface RemitStore {

  record NewClaim(UUID id, RemitItem.Claim item, boolean held) {}

  record Finding(int place, UUID claim, RemitIssue issue) {}

  record Ended(
      Remittance remittance,
      int claims,
      int held,
      long claimsCents,
      long providerCents,
      int providerEntries,
      UUID twin) {}

  record Decision(
      UUID id,
      long claimsCents,
      long providerCents,
      int claims,
      int held,
      State state,
      RemitIssue.Code reason,
      UUID twin) {}

  record Filter(State state, UUID payer, String trace, Long totalCents) {}

  record ShownClaim(RemittanceClaim claim, String patientName) {}

  Map<SetKey, UUID> sets(UUID file);

  void start(UUID file, List<RemitItem.Start> remittances);

  void add(UUID file, List<NewClaim> claims, List<RemitItem.Entries> entries);

  List<Original> originals(List<UUID> reversals);

  void letGo(List<UUID> claims);

  void note(UUID file, List<Finding> findings);

  List<UUID> ended(UUID file, List<Integer> places);

  List<Ended> summed(List<UUID> remittances);

  void decide(State from, List<Decision> decisions, Instant now);

  Optional<Remittance> find(UUID id);

  Optional<Remittance> lock(UUID id);

  List<RemittanceClaim> claims(UUID remittance, int after, int most);

  List<Remittance.ProviderAdjustment> providerAdjustments(UUID remittance, int most);

  void released(UUID id, int position, boolean isDone, Instant now);

  long waitingSince(Instant until);

  List<Remittance> page(Filter filter, UUID last, int most);

  Remittance.Detail detail(Remittance remittance, int most);

  List<ShownClaim> shown(UUID remittance, int after, int most);

  int sameClaims(UUID one, UUID other);

  boolean move(UUID id, State from, State to, Instant now);

  boolean assign(UUID id, UUID practice, UUID payer);
}
