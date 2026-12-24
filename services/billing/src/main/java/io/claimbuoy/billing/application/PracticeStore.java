package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Practice;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface PracticeStore {

  Practice add(String code, String name, String npi, String timeZone);

  Optional<Practice> find(UUID id);

  Practice save(Practice changed);

  List<Practice> after(String code, int most);

  List<Practice> open();

  int count(Set<UUID> ids);
}
