package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimStore.Added;
import io.claimbuoy.billing.application.ClaimStore.Batch;
import io.claimbuoy.billing.application.ClaimStore.Moved;
import io.claimbuoy.billing.application.ClaimStore.NewClaim;
import io.claimbuoy.billing.application.ClaimStore.Turned;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ClaimEvents {

  void created(Added added, NewClaim claim);

  void moved(List<Moved> moves, Instant at);

  void submitted(UUID batch, List<Turned> submissions, Instant at);

  void send(List<Batch> batches);
}
