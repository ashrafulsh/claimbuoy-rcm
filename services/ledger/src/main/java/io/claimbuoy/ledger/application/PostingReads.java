package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.JournalReads.Place;
import io.claimbuoy.ledger.application.PostingStore.State;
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

  Optional<Shown> find(UUID remittance);

  List<Shown> page(UUID practice, LocalDate lateUntil, Place after, int most);

  List<Shown> candidates(UUID practice, long cents, String reference, LocalDate day, int most);

  long late(LocalDate until);
}
