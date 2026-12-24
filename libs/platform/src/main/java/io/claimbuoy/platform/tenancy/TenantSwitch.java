package io.claimbuoy.platform.tenancy;

import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class TenantSwitch {

  private final JdbcClient database;

  TenantSwitch(JdbcClient database) {
    this.database = database;
  }

  public <T> T call(TenantScope other, Supplier<T> work) {
    TenantScope before = TenantContext.require();
    apply(other);
    T result = TenantContext.<T, RuntimeException>call(other, work::get);
    apply(before);
    return result;
  }

  private void apply(TenantScope scope) {
    database
        .sql(TenantJpaDialect.SETTINGS)
        .params(scope.tenant().toString(), scope.practiceSetting())
        .query((row, number) -> number)
        .single();
  }
}
