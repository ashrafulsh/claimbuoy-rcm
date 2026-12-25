package io.claimbuoy.ledger.application;

import java.util.List;

public interface ReasonRoleStore {

  void keepNewest(List<ReasonRole> roles);
}
