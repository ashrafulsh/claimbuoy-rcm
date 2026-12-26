package io.claimbuoy.edi.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public record OutboundBatch(
    UUID id,
    UUID practice,
    UUID payer,
    UUID partner,
    UUID file,
    Integer controlNumber,
    State state,
    Instant stateAt,
    String code,
    int claims,
    Instant lastPutAt,
    int notReceived,
    String lastAnswer,
    Instant lastAnswerAt,
    Instant sentAt) {

  public static final String NUMBER_REUSED = "CONTROL_NUMBER_REUSED";
  public static final Duration ON_ITS_WAY = Duration.ofMinutes(10);

  public enum State {
    BUILDING,
    PREPARED,
    SENDING,
    UNKNOWN,
    HELD,
    REFUSED,
    SENT,
    ABANDONED;

    public boolean waitsForAPerson() {
      return this == HELD || this == REFUSED;
    }

    public boolean isOver() {
      return waitsForAPerson() || this == SENT || this == ABANDONED;
    }
  }

  public boolean maySendAgain() {
    return state.waitsForAPerson() && !NUMBER_REUSED.equals(code);
  }

  public boolean mayBeGivenUp(Instant now) {
    return (state.waitsForAPerson() || state == State.UNKNOWN)
        && (lastPutAt == null || lastPutAt.plus(ON_ITS_WAY).isBefore(now));
  }
}
