package io.claimbuoy.ledger.domain.posting;

import java.util.UUID;

@FunctionalInterface
public interface RoleMap {

  Role of(UUID payer, String group, String reason);
}
