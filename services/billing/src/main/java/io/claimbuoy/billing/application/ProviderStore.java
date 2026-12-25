package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Provider;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProviderStore {

  Provider add(UUID practice, String npi, String firstName, String lastName, String taxonomy);

  Optional<Provider> find(UUID id);

  Provider save(Provider changed);

  List<Provider> after(String position, UUID practice, String text, int most);
}
