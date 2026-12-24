package io.claimbuoy.platform.slice;

import java.util.UUID;

public record SliceEvent(Kind kind, UUID checkId) {

  public enum Kind {
    STARTED,
    PARTNER_ANSWERED,
    SEARCH_ANSWERED
  }
}
