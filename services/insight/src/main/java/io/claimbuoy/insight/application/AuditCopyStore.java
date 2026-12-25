package io.claimbuoy.insight.application;

import io.claimbuoy.platform.audit.AuditVerifier.Anchor;
import java.util.List;

public interface AuditCopyStore {

  void add(List<AuditCopy> entries);

  List<Anchor> lastOfEachService();
}
