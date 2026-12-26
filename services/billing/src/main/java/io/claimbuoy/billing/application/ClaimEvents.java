package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimStore.Added;
import io.claimbuoy.billing.application.ClaimStore.Batch;
import io.claimbuoy.billing.application.ClaimStore.Moved;
import io.claimbuoy.billing.application.ClaimStore.NewClaim;
import io.claimbuoy.billing.application.ClaimStore.Try;
import java.time.Instant;
import java.util.List;

public interface ClaimEvents {

  void created(Added added, NewClaim claim);

  void moved(List<Moved> moves, Instant at);

  void submitted(List<Try> tries, Instant at);

  void send(List<Batch> batches);
}
