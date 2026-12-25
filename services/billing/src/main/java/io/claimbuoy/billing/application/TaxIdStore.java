package io.claimbuoy.billing.application;

import java.util.Optional;
import java.util.UUID;

public interface TaxIdStore {

  void keep(UUID practice, String taxId);

  Optional<String> of(UUID practice);
}
