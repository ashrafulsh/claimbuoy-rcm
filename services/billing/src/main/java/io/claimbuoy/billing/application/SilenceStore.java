package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.claim.StatusInquiry;
import java.time.Instant;
import java.util.List;

public interface SilenceStore {

  void raise(Instant now);

  List<StatusInquiry> askAboutUndecided(Instant now, int most);

  int silent();
}
