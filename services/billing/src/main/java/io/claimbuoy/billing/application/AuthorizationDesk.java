package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.PriorAuth;
import java.util.List;
import java.util.UUID;

public interface AuthorizationDesk {

  void ask(List<PriorAuth> authorizations, boolean aPersonWaits);

  List<String> texts(UUID authorization);
}
