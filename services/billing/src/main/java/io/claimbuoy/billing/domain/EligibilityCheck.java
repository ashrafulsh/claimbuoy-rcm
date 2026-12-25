package io.claimbuoy.billing.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record EligibilityCheck(
    UUID id,
    UUID practiceId,
    UUID coverageId,
    int coverageVersion,
    String serviceType,
    LocalDate onDate,
    String trace,
    Source source,
    Instant requestedAt,
    Instant answeredAt,
    Findings findings) {

  public enum Source {
    PERSON,
    BATCH
  }

  public enum State {
    REQUESTED,
    PENDING,
    ACTIVE,
    INACTIVE,
    NOT_FOUND,
    REJECTED,
    UNCLEAR,
    FAILED;

    public boolean isOpen() {
      return this == REQUESTED || this == PENDING;
    }

    public boolean isKeptForTheDay() {
      return !isOpen() && this != REJECTED && this != FAILED;
    }
  }

  public enum Trouble {
    NO_ANSWER,
    NO_PARTNER,
    NOT_WRITABLE
  }

  public record Benefit(
      String kind,
      String covered,
      List<String> serviceTypes,
      String period,
      Long cents,
      BigDecimal share,
      String inNetwork,
      String procedure) {}

  public record Findings(
      State state,
      Trouble trouble,
      Long copayCents,
      BigDecimal coinsurance,
      Long deductibleTotalCents,
      Long deductibleLeftCents,
      LocalDate endedOn,
      boolean otherMember,
      boolean texts,
      List<String> refusals,
      List<Benefit> benefits) {

    public Findings {
      refusals = refusals == null ? List.of() : List.copyOf(refusals);
      benefits = benefits == null ? List.of() : List.copyOf(benefits);
    }

    public static Findings only(State state) {
      return only(state, null);
    }

    public static Findings only(State state, Trouble trouble) {
      return new Findings(
          state, trouble, null, null, null, null, null, false, false, List.of(), List.of());
    }
  }

  public State state() {
    return findings.state();
  }

  public EligibilityCheck answered(Findings said, Instant at) {
    return new EligibilityCheck(
        id,
        practiceId,
        coverageId,
        coverageVersion,
        serviceType,
        onDate,
        trace,
        source,
        requestedAt,
        at,
        said);
  }

  public boolean endsEarlierThan(Days recorded) {
    LocalDate ended = findings.endedOn();
    return ended != null
        && !ended.isBefore(recorded.first())
        && (recorded.last() == null || ended.isBefore(recorded.last()));
  }
}
