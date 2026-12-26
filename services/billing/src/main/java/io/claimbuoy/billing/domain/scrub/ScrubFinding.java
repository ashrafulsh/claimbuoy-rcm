package io.claimbuoy.billing.domain.scrub;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record ScrubFinding(
    String code,
    ScrubRule.Severity severity,
    Integer lineNo,
    Map<String, Object> inputs,
    String message) {

  public ScrubFinding {
    inputs = Collections.unmodifiableMap(new LinkedHashMap<>(inputs));
  }
}
