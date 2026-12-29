package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Move;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.Reversal.Original;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface ReversalStore {

  record Found(
      UUID reversal,
      Original original,
      boolean hasNewDecision,
      UUID claim,
      PaidClaim file,
      List<UUID> chargeLines,
      List<UUID> decidedLines,
      long order,
      LocalDate paidOn,
      String trace) {
    public Found {
      chargeLines = List.copyOf(chargeLines);
      decidedLines = List.copyOf(decidedLines);
    }
  }

  record Entries(UUID newest, List<JournalLine> lines) {
    public Entries {
      lines = List.copyOf(lines);
    }
  }

  record Later(long order, Move move) {}

  record Undone(
      UUID id, UUID practice, Move move, String causeType, UUID cause, int attempt, UUID entry) {}

  record Link(UUID reversal, UUID reverses, UUID cancels, String note) {}

  List<Found> originals(Collection<UUID> reversals, boolean isAnyAmount);

  void holdExceptions(Collection<UUID> postings);

  void holdPostings(Collection<UUID> postings);

  Map<UUID, Entries> entries(Collection<UUID> postings);

  Map<UUID, List<Later>> laterMoves(Map<UUID, Long> orderOfLine);

  void undone(List<Undone> moves);

  void reversed(Collection<UUID> postings);

  void restored(Collection<UUID> postings);

  void cancelled(Collection<UUID> postings);

  void link(List<Link> links);

  void lookAtCorrections(Collection<UUID> claims, Duration patience);

  Set<UUID> corrected(Collection<UUID> claims);

  boolean mayOmitThePatientPart(UUID payer, LocalDate day);
}
