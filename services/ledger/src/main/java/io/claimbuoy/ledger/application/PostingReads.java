package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.JournalReads.Place;
import io.claimbuoy.ledger.application.PostingStore.ClaimState;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PostingReads {

  record Shown(
      UUID remittance,
      UUID practice,
      UUID payer,
      String payerName,
      String trace,
      LocalDate day,
      long totalCents,
      int claimCount,
      int staged,
      int posted,
      int parked,
      State state,
      LocalDate depositDay) {

    public boolean waitsForDeposit() {
      return depositDay == null && totalCents > 0 && state.isBooked();
    }
  }

  enum Role {
    DECISION,
    REVERSAL,
    CORRECTION
  }

  record ClaimBlock(
      UUID id,
      UUID remittance,
      String trace,
      LocalDate day,
      Role role,
      ClaimState state,
      PaidClaim file,
      UUID waitsAs) {}

  List<ClaimBlock> ofClaim(UUID practice, UUID claim, int most);

  Optional<Shown> find(UUID remittance);

  List<Shown> page(UUID practice, LocalDate lateUntil, Place after, int most);

  List<Shown> candidates(UUID practice, long cents, String reference, LocalDate day, int most);

  long late(LocalDate until);
}
