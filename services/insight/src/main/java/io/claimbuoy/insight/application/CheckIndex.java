package io.claimbuoy.insight.application;

import java.util.List;
import java.util.UUID;

public interface CheckIndex {

  void add(List<UUID> checkIds);
}
