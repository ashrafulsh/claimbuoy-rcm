package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.billing.domain.Tenant;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

public class Workplaces {

  public record Workplace(Tenant tenant, List<Practice> practices) {}

  private final TenantStore tenants;
  private final PracticeStore practices;

  public Workplaces(TenantStore tenants, PracticeStore practices) {
    this.tenants = tenants;
    this.practices = practices;
  }

  @Transactional(readOnly = true)
  public Workplace current() {
    return new Workplace(tenants.get(TenantContext.require().tenant()), practices.open());
  }
}
