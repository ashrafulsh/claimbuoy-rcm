package io.claimbuoy.payersim.application;

import io.claimbuoy.payersim.domain.SentClaim;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ClaimStore {

  record Known(
      String payerRef,
      String memberId,
      String pcn,
      String frequency,
      long chargeCents,
      boolean answered,
      Instant at) {}

  void keep(String partner, UUID file, List<SentClaim> claims);

  List<Known> last(String partner);
}
