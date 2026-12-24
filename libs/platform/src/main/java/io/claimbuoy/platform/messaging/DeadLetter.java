package io.claimbuoy.platform.messaging;

import java.time.Instant;
import java.util.UUID;

record DeadLetter(
    String id,
    String kind,
    String source,
    String reader,
    String type,
    UUID messageId,
    UUID tenantId,
    Instant at,
    Integer attempts,
    String error,
    String state) {

  static final String EVENT = "EVENT";
  static final String JOB = "JOB";
  static final String UNSENT = "UNSENT";
  static final String OPEN = "PARKED";
}
