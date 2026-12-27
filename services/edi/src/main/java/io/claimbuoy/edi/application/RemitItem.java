package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.RemitIssue;
import io.claimbuoy.x12.X12Event.ProviderAdjustment;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitHeader;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public sealed interface RemitItem {

  int place();

  record Start(int place, UUID set, RemitHeader header) implements RemitItem {}

  record Claim(int place, RemitClaim claim, List<RemitIssue> issues) implements RemitItem {
    public Claim {
      issues = List.copyOf(issues);
    }
  }

  record Entries(int place, LocalDate periodEnd, List<ProviderAdjustment> entries)
      implements RemitItem {
    public Entries {
      entries = List.copyOf(entries);
    }
  }

  record End(int place) implements RemitItem {}
}
