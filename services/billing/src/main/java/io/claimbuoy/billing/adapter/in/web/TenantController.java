package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.NewAdministrator;
import io.claimbuoy.billing.adapter.in.web.generated.NewTenant;
import io.claimbuoy.billing.adapter.in.web.generated.Tenant;
import io.claimbuoy.billing.adapter.in.web.generated.TenantPage;
import io.claimbuoy.billing.adapter.in.web.generated.TenantStatus;
import io.claimbuoy.billing.adapter.in.web.generated.TenantsApi;
import io.claimbuoy.billing.application.Tenants;
import io.claimbuoy.platform.web.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TenantController implements TenantsApi {

  private final Tenants tenants;

  TenantController(Tenants tenants) {
    this.tenants = tenants;
  }

  @Override
  public ResponseEntity<TenantPage> listTenants(Integer limit, String cursor) {
    Page<io.claimbuoy.billing.domain.Tenant> page = tenants.page(cursor, limit);
    return ResponseEntity.ok(
        new TenantPage(page.items().stream().map(TenantController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<Tenant> addTenant(String idempotencyKey, NewTenant wanted) {
    NewAdministrator first =
        wanted.getAdministrator() == null ? new NewAdministrator() : wanted.getAdministrator();
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            shown(
                tenants.add(
                    wanted.getName(),
                    first.getUsername(),
                    first.getName(),
                    first.getEmail(),
                    first.getPassword())));
  }

  private static Tenant shown(io.claimbuoy.billing.domain.Tenant tenant) {
    return new Tenant(tenant.id(), tenant.name(), TenantStatus.valueOf(tenant.status().name()));
  }
}
