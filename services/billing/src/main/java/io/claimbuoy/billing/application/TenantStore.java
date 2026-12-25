package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Tenant;
import java.util.List;
import java.util.UUID;

public interface TenantStore {

  Tenant add(String name);

  Tenant get(UUID id);

  boolean isDemo();

  List<Tenant> after(String name, int most);
}
