package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.FeeRow;
import io.claimbuoy.billing.domain.FeeSchedule;
import io.claimbuoy.billing.domain.pricing.Fee;
import io.claimbuoy.billing.domain.pricing.PriceList;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface FeeScheduleStore {

  FeeSchedule add(UUID payer, UUID practice, String name, String version, Days effective);

  Optional<UUID> priceList(UUID practice, LocalDate day);

  default PriceList prices(UUID practice, LocalDate day, Set<String> codes) {
    UUID list = codes.isEmpty() ? null : priceList(practice, day).orElse(null);
    return list == null ? PriceList.none() : new PriceList(list, fees(Set.of(list), codes));
  }

  Optional<FeeSchedule> find(UUID id);

  List<FeeSchedule> before(UUID payer, UUID last, int most);

  Set<UUID> ofPayer(UUID payer, Set<UUID> ids);

  boolean use(Set<UUID> ids);

  List<Fee> fees(Set<UUID> schedules, Set<String> codes);

  boolean beginLoad(UUID id, UUID load);

  void clear(UUID id, UUID load);

  List<BadRow> store(UUID id, UUID load, List<FeeRow> slice);

  List<BadRow> crowded(UUID id, int most);

  FeeSchedule endLoad(UUID id, UUID load, FeeSchedule.Status status, long rows, List<BadRow> bad);

  void abandonLoad(UUID id, UUID load);

  void removeAbandonedLoads();
}
