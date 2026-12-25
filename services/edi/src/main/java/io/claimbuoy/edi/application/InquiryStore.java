package io.claimbuoy.edi.application;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

public interface InquiryStore {

  enum State {
    OPEN,
    ANSWERED,
    FAILED
  }

  record Inquiry(
      UUID id,
      UUID check,
      UUID practice,
      UUID partner,
      UUID request,
      UUID response,
      State state,
      boolean isBeingAsked) {}

  Optional<Inquiry> byTrace(String trace);

  Optional<Inquiry> byCheck(UUID check);

  Optional<UUID> open(UUID partner, UUID practice, String trace, UUID check);

  void written(UUID id, UUID request);

  boolean claim(UUID id, Duration time);

  void release(UUID id);

  boolean answered(UUID id, UUID response);

  int unanswered(UUID id, String error, int most);
}
