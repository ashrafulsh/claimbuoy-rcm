package io.claimbuoy.platform.web;

import io.claimbuoy.platform.tenancy.TenantScope;
import java.util.Set;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

public record Caller(TenantScope scope, String name, Set<String> roles, Set<String> permissions) {

  private static final String NAME = Caller.class.getName();

  public Caller {
    roles = Set.copyOf(roles);
    permissions = Set.copyOf(permissions);
  }

  public static Caller current() {
    return (Caller)
        RequestContextHolder.currentRequestAttributes()
            .getAttribute(NAME, RequestAttributes.SCOPE_REQUEST);
  }

  void remember() {
    RequestContextHolder.currentRequestAttributes()
        .setAttribute(NAME, this, RequestAttributes.SCOPE_REQUEST);
  }

  public boolean isPlatform() {
    return scope.tenant().equals(TenantScope.SYSTEM);
  }
}
