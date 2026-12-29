package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.domain.posting.OurClaim;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.Reason;
import io.claimbuoy.ledger.domain.posting.RoleMap;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface PostingStore {

  enum State {
    STAGING,
    POSTING,
    POSTED,
    POSTED_WITH_EXCEPTIONS,
    POSTED_WITH_DIFFERENCE,
    UNPOSTING,
    UNPOSTED;

    public boolean isLeaving() {
      return this == UNPOSTING || this == UNPOSTED;
    }

    public boolean isBooked() {
      return this == POSTED || this == POSTED_WITH_EXCEPTIONS || this == POSTED_WITH_DIFFERENCE;
    }
  }

  enum ClaimState {
    STAGED,
    POSTED,
    PARKED,
    NO_MONEY,
    UNPOSTED,
    REVERSED,
    CANCELLED
  }

  record Payment(
      UUID id,
      UUID practice,
      UUID payer,
      String trace,
      LocalDate day,
      long totalCents,
      int claimCount,
      State state) {}

  record ProviderEntry(
      UUID id,
      UUID remittance,
      UUID practice,
      UUID payer,
      String reason,
      String reference,
      long cents) {}

  record StagedClaim(UUID remittance, UUID practice, int position, PaidClaim claim) {}

  record Waiting(UUID id, int position, int attempt, PaidClaim claim) {}

  record Result(
      UUID id,
      ClaimState state,
      UUID claim,
      UUID entry,
      List<UUID> chargeLines,
      List<UUID> decidedLines) {
    public Result {
      chargeLines = List.copyOf(chargeLines);
      decidedLines = List.copyOf(decidedLines);
    }
  }

  record NewException(
      UUID claimPosting, UUID providerEntry, Reason reason, List<String> codes, long cents) {
    public NewException {
      codes = List.copyOf(codes);
    }
  }

  record Backlog(long exceptions, long stuck) {}

  record Share(long claims, long alone) {}

  void open(List<Payment> payments, List<ProviderEntry> entries);

  void stage(List<StagedClaim> claims);

  void told(Collection<UUID> remittances);

  List<UUID> ready(Collection<UUID> remittances);

  Optional<Payment> find(UUID remittance);

  List<Waiting> waiting(UUID remittance, int after, int most);

  boolean isLeaving(UUID claim);

  void holdClaims(UUID practice, Collection<String> numbers, Collection<UUID> chosen);

  Map<String, OurClaim> claims(UUID practice, Collection<String> numbers, Collection<UUID> chosen);

  RoleMap roles(UUID payer);

  void settle(UUID remittance, List<Result> results);

  void park(Payment payment, List<NewException> exceptions);

  List<ProviderEntry> providerEntries(UUID remittance, int most);

  State finish(UUID remittance);

  Backlog backlog(Duration patience);

  Share share(Duration back);
}
