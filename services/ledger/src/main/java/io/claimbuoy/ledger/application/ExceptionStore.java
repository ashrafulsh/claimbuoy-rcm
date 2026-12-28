package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.Result;
import io.claimbuoy.ledger.application.PostingStore.Waiting;
import io.claimbuoy.ledger.domain.posting.ByHand.Typed;
import io.claimbuoy.ledger.domain.posting.Reason;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface ExceptionStore {

  record Wanted(UUID practice, Reason reason, UUID remittance) {}

  record Place(Instant at, UUID id) {}

  record Group(Reason reason, long count, long cents, Instant oldest) {}

  record Row(
      UUID id,
      UUID practice,
      UUID remittance,
      Reason reason,
      List<String> codes,
      long cents,
      boolean isSolved,
      String solution,
      Instant createdAt,
      Instant solvedAt,
      String trace,
      LocalDate paymentDate,
      String payerName,
      String number) {
    public Row {
      codes = List.copyOf(codes);
    }
  }

  record Known(
      Row row, Payment payment, Waiting claim, UUID chosenClaim, Map<Integer, UUID> lines) {
    public Known {
      lines = Map.copyOf(lines);
    }
  }

  record Candidate(
      UUID id,
      String number,
      String patientNumber,
      LocalDate serviceDate,
      long chargeCents,
      long openCents) {}

  record Booking(long paidCents, long contractCents, long governmentCents, long patientCents) {}

  record StillOpen(
      UUID exception,
      UUID claimPosting,
      Reason reason,
      List<String> codes,
      UUID claim,
      Map<Integer, UUID> lines) {
    public StillOpen {
      codes = List.copyOf(codes);
      lines = Map.copyOf(lines);
    }
  }

  record Solved(
      UUID exception, String solution, String note, List<Typed> typed, List<Typed> figures) {
    public Solved {
      typed = List.copyOf(typed);
      figures = List.copyOf(figures);
    }
  }

  List<Group> groups(UUID practice);

  List<Row> page(Wanted wanted, Place after, int most);

  Optional<Known> find(UUID id);

  Optional<Known> hold(UUID id);

  List<UUID> foundLater(Duration patience, int most);

  List<Known> holdFoundLater(UUID remittance, Duration patience, int most);

  List<Known> holdReplaced(UUID remittance, UUID after, int most);

  List<Candidate> candidates(
      UUID practice, UUID payer, String number, Collection<Long> charges, int most);

  Map<UUID, Booking> booked(Collection<UUID> claims);

  void keepOpen(List<StillOpen> exceptions);

  void solve(UUID remittance, List<Solved> exceptions, List<Result> results);
}
