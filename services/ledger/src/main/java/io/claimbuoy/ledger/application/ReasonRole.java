package io.claimbuoy.ledger.application;

import java.util.UUID;

public record ReasonRole(
    UUID mappingId, UUID payerId, String group, String reasonCode, String role, int version) {}
