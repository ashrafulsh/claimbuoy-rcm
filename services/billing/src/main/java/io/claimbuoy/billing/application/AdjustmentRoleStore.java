package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.AdjustmentGroup;
import io.claimbuoy.billing.domain.AdjustmentRole;
import io.claimbuoy.billing.domain.AdjustmentRole.Mapping;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdjustmentRoleStore {

  Mapping add(UUID payer, AdjustmentGroup group, String reason, AdjustmentRole role);

  Optional<Mapping> find(UUID id);

  Mapping save(Mapping changed);

  List<Mapping> after(String position, int most);
}
