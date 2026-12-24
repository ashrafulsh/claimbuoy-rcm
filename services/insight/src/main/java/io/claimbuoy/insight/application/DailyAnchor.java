package io.claimbuoy.insight.application;

import io.claimbuoy.platform.audit.Anchors;
import io.claimbuoy.platform.audit.AuditVerifier.Anchor;
import io.claimbuoy.platform.reference.TenantRefs;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class DailyAnchor {

  private final AuditCopyStore copies;
  private final TenantRefs tenants;
  private final Anchors anchors;
  private final Clock clock;

  DailyAnchor(AuditCopyStore copies, TenantRefs tenants, Anchors anchors, Clock clock) {
    this.copies = copies;
    this.tenants = tenants;
    this.anchors = anchors;
    this.clock = clock;
  }

  public void write() {
    LocalDate today = LocalDate.now(clock);
    if (!anchors.isKept() || anchors.has(today)) {
      return;
    }
    Set<UUID> everybody = new TreeSet<>(tenants.ids());
    everybody.add(TenantScope.SYSTEM);
    anchors.all().forEach(anchor -> everybody.add(anchor.tenant()));
    List<Anchor> last =
        everybody.stream()
            .flatMap(
                tenant ->
                    TenantContext.<List<Anchor>, RuntimeException>call(
                        TenantScope.wholeTenant(tenant), copies::lastOfEachService)
                        .stream())
            .toList();
    if (!last.isEmpty()) {
      anchors.write(today, last);
    }
  }
}
