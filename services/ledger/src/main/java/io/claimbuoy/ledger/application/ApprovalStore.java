package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.PostingExceptions.Ask;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApprovalStore {

  enum Kind {
    UNPOST_CLAIM("CLAIM_POSTING", false),
    UNPOST_FILE("REMITTANCE", false),
    POST_BY_HAND("POSTING_EXCEPTION", true),
    ACCEPT_TAKEBACK("POSTING_EXCEPTION", true);

    private final String subject;
    private final boolean isGivingUp;

    Kind(String subject, boolean isGivingUp) {
      this.subject = subject;
      this.isGivingUp = isGivingUp;
    }

    public String subject() {
      return subject;
    }

    public boolean isGivingUp() {
      return isGivingUp;
    }
  }

  enum State {
    OPEN,
    APPROVED,
    REFUSED,
    STALE,
    CANCELLED
  }

  record Detail(UUID remittance, String number, String askedBy, String seen, Ask ask) {}

  record NewRequest(
      Kind kind, UUID practice, UUID subject, long cents, String reason, Detail detail) {}

  record Request(
      UUID id,
      UUID practice,
      Kind kind,
      UUID subject,
      long cents,
      String reason,
      State state,
      UUID requestedBy,
      Instant requestedAt,
      Instant decidedAt,
      String decisionNote,
      Detail detail,
      String trace,
      LocalDate paymentDate,
      String payerName) {}

  Optional<UUID> add(NewRequest request);

  Optional<Request> find(UUID id);

  Optional<Request> hold(UUID id);

  Optional<Request> waiting(UUID subject);

  List<Request> page(UUID practice, State state, UUID after, int most);

  void decide(UUID id, State state, String note);
}
