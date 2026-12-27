package io.claimbuoy.edi.application;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface InquiryStore {

  enum Kind {
    ELIGIBILITY,
    AUTHORIZATION,
    STATUS
  }

  enum State {
    OPEN,
    ANSWERED,
    FAILED
  }

  record Inquiry(
      UUID id,
      UUID subject,
      UUID practice,
      UUID partner,
      String trace,
      UUID request,
      UUID response,
      State state,
      boolean isBeingAsked,
      boolean isRepeated) {}

  Optional<Inquiry> byTrace(Kind kind, String trace, int round);

  Optional<Inquiry> lastOf(Kind kind, UUID subject);

  Optional<Inquiry> lastAnswered(Kind kind, UUID subject);

  List<Inquiry> lastOfTraces(Kind kind, UUID partner, Set<String> traces);

  Optional<UUID> open(
      Kind kind, UUID partner, UUID practice, String trace, int round, UUID subject);

  void written(UUID id, UUID request);

  boolean claim(UUID id, Duration time);

  void release(UUID id);

  boolean answered(UUID id, UUID response);

  void answeredByFile(List<UUID> ids, UUID response);

  int unanswered(UUID id, String error, int most);
}
