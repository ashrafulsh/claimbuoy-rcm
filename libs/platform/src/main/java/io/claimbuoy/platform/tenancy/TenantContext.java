package io.claimbuoy.platform.tenancy;

import java.util.Optional;
import org.slf4j.MDC;

public final class TenantContext {

  private static final ScopedValue<TenantScope> CURRENT = ScopedValue.newInstance();

  private static final String LOGGED_AS = "tenant_id";

  private TenantContext() {}

  public static <R, X extends Throwable> R call(
      TenantScope scope, ScopedValue.CallableOp<? extends R, X> work) throws X {
    String before = MDC.get(LOGGED_AS);
    MDC.put(LOGGED_AS, scope.tenant().toString());
    try {
      return ScopedValue.where(CURRENT, scope).call(work);
    } finally {
      if (before == null) {
        MDC.remove(LOGGED_AS);
      } else {
        MDC.put(LOGGED_AS, before);
      }
    }
  }

  public static void run(TenantScope scope, Runnable work) {
    call(
        scope,
        () -> {
          work.run();
          return null;
        });
  }

  public static Optional<TenantScope> current() {
    return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
  }

  public static TenantScope require() {
    return current().orElseThrow(() -> new IllegalStateException("no tenant is set"));
  }
}
