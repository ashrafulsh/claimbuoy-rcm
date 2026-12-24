package io.claimbuoy.platform.audit;

import io.claimbuoy.platform.messaging.MessagingTest;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

abstract class AuditTest extends MessagingTest {

  static final UUID PRACTICE = UUID.fromString("0198c000-0000-7000-8000-0000000000c1");
  static final UUID PERSON = UUID.fromString("0198c000-0000-7000-8000-0000000000d1");

  final UUID tenant = UUID.randomUUID();

  @Autowired Deeds deeds;
  @Autowired AuditVerifier verifier;
  @Autowired TransactionTemplate transaction;

  void asClerk(Runnable work) {
    TenantContext.run(new TenantScope(tenant, PERSON, false, Set.of(PRACTICE)), work);
  }

  void rename(int times) {
    asClerk(() -> deeds.rename(PRACTICE, "Quill", "Quill Family Practice", times));
  }

  <T> T reading(Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        TenantScope.wholeTenant(tenant), () -> transaction.execute(status -> work.get()));
  }

  List<Map<String, Object>> entries() {
    return reading(
        () ->
            database
                .sql(
                    "select *, detail::text as said from audit_log where tenant_id = ? order by seq")
                .param(tenant)
                .query()
                .listOfRows());
  }

  List<Long> numbers() {
    return entries().stream().map(entry -> (Long) entry.get("seq")).toList();
  }

  AuditVerifier.Chain checked(List<AuditVerifier.Anchor> anchors) {
    return reading(() -> verifier.check(anchors));
  }

  void asOwner(String... statements) {
    asOwner(tenant, statements);
  }
}
