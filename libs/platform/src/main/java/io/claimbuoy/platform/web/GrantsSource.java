package io.claimbuoy.platform.web;

import java.util.Optional;
import java.util.UUID;

public interface GrantsSource {

  Optional<Grants> of(UUID tenant, UUID subject);
}
