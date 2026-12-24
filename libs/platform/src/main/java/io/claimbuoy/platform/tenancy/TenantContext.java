package io.claimbuoy.platform.tenancy;

import java.util.Optional;

public final class TenantContext {

  private static final ScopedValue<TenantScope> CURRENT = ScopedValue.newInstance();

  private TenantContext() {}

  public static <R, X extends Throwable> R call(
      TenantScope scope, ScopedValue.CallableOp<? extends R, X> work) throws X {
    return ScopedValue.where(CURRENT, scope).call(work);
  }

  public static void run(TenantScope scope, Runnable work) {
    ScopedValue.where(CURRENT, scope).run(work);
  }

  public static Optional<TenantScope> current() {
    return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
  }

  public static TenantScope require() {
    return current().orElseThrow(() -> new IllegalStateException("no tenant is set"));
  }
}
