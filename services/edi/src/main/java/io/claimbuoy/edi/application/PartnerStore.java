package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.ControlNumbers;
import io.claimbuoy.edi.domain.Partner;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerStore {

  enum Counter {
    ISA,
    GS,
    ST
  }

  Partner add(Partner.Details details, String secret);

  Partner save(Partner partner, String newSecret);

  Optional<Partner> find(UUID id);

  Optional<Partner> ofPayer(UUID payer);

  Optional<String> secret(UUID id);

  List<Partner> after(UUID last, int most);

  boolean payersExist(List<UUID> payers);

  List<UUID> due(Instant now, Instant until);

  void polled(UUID id);

  void contacted(UUID id, Instant at);

  void troubled(UUID id, String trouble);

  Optional<Instant> oldestContact();

  ControlNumbers take(UUID partner, Counter counter, int count);
}
