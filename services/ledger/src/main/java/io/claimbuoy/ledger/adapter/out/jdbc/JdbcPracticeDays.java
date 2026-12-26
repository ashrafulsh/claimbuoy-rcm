package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.PracticeDays;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPracticeDays implements PracticeDays {

  private final JdbcClient database;

  JdbcPracticeDays(JdbcClient database) {
    this.database = database;
  }

  @Override
  public Map<UUID, ZoneId> zones(Collection<UUID> practices) {
    Map<UUID, ZoneId> zones = new HashMap<>();
    database
        .sql("select practice_id, time_zone from practice_ref where practice_id = any(:practices)")
        .param("practices", practices.toArray(UUID[]::new))
        .query(
            row -> {
              zones.put(
                  row.getObject("practice_id", UUID.class), ZoneId.of(row.getString("time_zone")));
            });
    return zones;
  }
}
