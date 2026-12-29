package io.claimbuoy.ledger.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LedgerTaskStore {

  enum TaskKind {
    WAIT_CORRECTION,
    TAKEBACK_UNKNOWN,
    CARRY_FORWARD_OPEN,
    PROVIDER_LEVEL_REVIEW,
    WRITE_OFF_BACK
  }

  enum TaskState {
    OPEN,
    DONE
  }

  enum EntryState {
    PARKED,
    OPEN,
    LINKED,
    REVIEW,
    DONE,
    UNPOSTED
  }

  record Task(
      UUID id,
      UUID practice,
      TaskKind kind,
      TaskState state,
      String payerName,
      LocalDate dueOn,
      Instant createdAt,
      String note,
      String number,
      UUID claim,
      UUID remittance) {}

  record Entry(
      UUID id,
      UUID practice,
      UUID remittance,
      String trace,
      LocalDate paymentDate,
      String payerName,
      String reason,
      String reference,
      long cents,
      EntryState state,
      UUID claim,
      String number) {}

  List<Task> tasks(UUID practice, TaskKind kind, TaskState state, UUID after, int most);

  Optional<Task> hold(UUID task);

  void close(UUID task, String note);

  List<Entry> entries(UUID practice, EntryState state, UUID before, int most);

  Optional<Entry> holdEntry(UUID entry);

  boolean link(UUID entry, String payerClaimNumber);

  void reviewed(UUID entry, String note);
}
