package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Patient.Address;
import java.util.Optional;
import java.util.UUID;

public interface PracticeAddressStore {

  void keep(UUID practice, Address address);

  Optional<Address> of(UUID practice);

  boolean isComplete(UUID practice);
}
