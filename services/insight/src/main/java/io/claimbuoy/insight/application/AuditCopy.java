package io.claimbuoy.insight.application;

import java.time.Instant;
import java.util.UUID;

public record AuditCopy(
    String service,
    long seq,
    Instant at,
    UUID actorId,
    String action,
    String entityType,
    UUID entityId,
    UUID practiceId,
    String outcome,
    String hash) {}
