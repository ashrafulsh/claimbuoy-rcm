package io.claimbuoy.platform.web;

import io.claimbuoy.platform.tenancy.TenantScope;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

public record Caller(
    TenantScope scope,
    String name,
    Set<String> roles,
    Set<String> permissions,
    String address,
    boolean isService) {

  private static final String NAME = Caller.class.getName();

  public Caller {
    roles = Set.copyOf(roles);
    permissions = Set.copyOf(permissions);
  }

  static Caller stranger(UUID tenant, String subject, String address) {
    TenantScope scope = tenant == null ? TenantScope.system(null) : TenantScope.wholeTenant(tenant);
    return new Caller(scope, subject, Set.of(), Set.of(), address, false);
  }

  static Caller strangeService(String client) {
    return new Caller(TenantScope.system(null), client, Set.of(), Set.of(), null, true);
  }

  public static Caller current() {
    return (Caller)
        RequestContextHolder.currentRequestAttributes()
            .getAttribute(NAME, RequestAttributes.SCOPE_REQUEST);
  }

  public static Optional<Caller> ifAny() {
    RequestAttributes request = RequestContextHolder.getRequestAttributes();
    return Optional.ofNullable(request)
        .map(now -> (Caller) now.getAttribute(NAME, RequestAttributes.SCOPE_REQUEST));
  }

  void remember() {
    RequestContextHolder.currentRequestAttributes()
        .setAttribute(NAME, this, RequestAttributes.SCOPE_REQUEST);
  }

  public boolean isPlatform() {
    return scope.tenant().equals(TenantScope.SYSTEM);
  }
}
