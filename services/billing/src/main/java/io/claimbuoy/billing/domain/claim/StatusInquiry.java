package io.claimbuoy.billing.domain.claim;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record StatusInquiry(
    UUID id,
    UUID claim,
    UUID submission,
    UUID practice,
    String trace,
    Source source,
    Instant requestedAt,
    Instant answeredAt,
    Report report) {

  public enum Source {
    PERSON,
    WATCH
  }

  public enum Trouble {
    NO_ANSWER,
    NO_PARTNER,
    NOT_WRITABLE
  }

  public enum State {
    REQUESTED,
    QUEUED,
    IN_PROCESS,
    FINALIZED,
    NOT_FOUND,
    UNCLEAR,
    FAILED;

    public boolean isOpen() {
      return this == REQUESTED || this == QUEUED;
    }

    public static State of(Collection<String> categories, Map<String, CategoryRole> roles) {
      Set<CategoryRole> given =
          categories.stream().map(roles::get).filter(Objects::nonNull).collect(Collectors.toSet());
      if (given.contains(CategoryRole.FINALIZED)) {
        return FINALIZED;
      }
      if (given.contains(CategoryRole.PENDING) || given.contains(CategoryRole.ACCEPTED)) {
        return IN_PROCESS;
      }
      return given.isEmpty() ? UNCLEAR : NOT_FOUND;
    }
  }

  public record Report(
      State state, Trouble trouble, String reason, LocalDate reportedOn, Long paidCents) {

    public static Report failed(Trouble trouble) {
      return new Report(State.FAILED, trouble, null, null, null);
    }
  }

  public StatusInquiry answered(Report report, Instant now) {
    return new StatusInquiry(
        id, claim, submission, practice, trace, source, requestedAt, now, report);
  }
}
