package io.claimbuoy.fixture.application;

import io.claimbuoy.platform.audit.NotAudited;
import org.springframework.transaction.annotation.Transactional;

@NotAudited(because = "another service has the entry")
public class NotAuditedWrites {

  @Transactional
  public void change() {}
}
