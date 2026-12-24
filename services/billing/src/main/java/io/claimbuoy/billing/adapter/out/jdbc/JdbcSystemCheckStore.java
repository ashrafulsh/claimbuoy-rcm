package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.CheckedTiers;
import io.claimbuoy.billing.application.SystemCheckStore;
import io.claimbuoy.billing.domain.CheckStatus;
import io.claimbuoy.billing.domain.SystemCheck;
import io.claimbuoy.billing.domain.Tier;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcSystemCheckStore implements SystemCheckStore {

  private static final String SELECT =
      """
      select id, started_at, postgres_ms, kafka_ms, rabbit_ms, redis_ms, search_ms
        from system_check
      """;

  private final JdbcClient database;
  private final NamedParameterJdbcTemplate batches;
  private final CheckedTiers tiers;

  JdbcSystemCheckStore(
      JdbcClient database, NamedParameterJdbcTemplate batches, CheckedTiers tiers) {
    this.database = database;
    this.batches = batches;
    this.tiers = tiers;
  }

  @Override
  public UUID add(SystemCheck check) {
    return database
        .sql(
            """
            insert into system_check (status, started_at)
            values ('RUNNING', :startedAt)
            returning id
            """)
        .param("startedAt", utc(check.startedAt()))
        .query(UUID.class)
        .single();
  }

  @Override
  public Optional<SystemCheck> find(UUID id) {
    return database.sql(SELECT + " where id = :id").param("id", id).query(this::check).optional();
  }

  @Override
  public Map<UUID, SystemCheck> findForUpdate(Set<UUID> ids) {
    Map<UUID, SystemCheck> found = new HashMap<>();
    database
        .sql(SELECT + " where id = any(:ids) order by id for update")
        .param("ids", ids.toArray(UUID[]::new))
        .query(
            row -> {
              found.put(row.getObject("id", UUID.class), check(row, 0));
            });
    return found;
  }

  @Override
  public void save(Map<UUID, SystemCheck> checks, Instant now) {
    batches.batchUpdate(
        """
        update system_check
           set status = :status,
               postgres_ms = :postgres,
               kafka_ms = :kafka,
               rabbit_ms = :rabbit,
               redis_ms = :redis,
               search_ms = :search,
               finished_at = coalesce(finished_at, :finishedAt)
         where id = :id and status = 'RUNNING'
        """,
        checks.entrySet().stream()
            .map(entry -> row(entry.getKey(), entry.getValue(), now))
            .toArray(SqlParameterSource[]::new));
  }

  private static SqlParameterSource row(UUID id, SystemCheck check, Instant now) {
    CheckStatus status = check.statusAt(now);
    MapSqlParameterSource row =
        new MapSqlParameterSource("id", id)
            .addValue("status", status.name())
            .addValue(
                "finishedAt",
                status == CheckStatus.RUNNING ? null : utc(now),
                Types.TIMESTAMP_WITH_TIMEZONE);
    for (Tier tier : Tier.values()) {
      row.addValue(tier.name().toLowerCase(Locale.ROOT), check.answers().get(tier), Types.INTEGER);
    }
    return row;
  }

  @Override
  public int failStartedBefore(Instant limit, Instant now) {
    return database
        .sql(
            """
            update system_check
               set status = 'FAILED', finished_at = :now
             where status = 'RUNNING' and started_at <= :limit
            """)
        .param("now", utc(now))
        .param("limit", utc(limit))
        .update();
  }

  private SystemCheck check(ResultSet row, int number) throws SQLException {
    Map<Tier, Integer> answers = new EnumMap<>(Tier.class);
    for (Tier tier : Tier.values()) {
      Integer milliseconds = row.getObject(column(tier), Integer.class);
      if (milliseconds != null) {
        answers.put(tier, milliseconds);
      }
    }
    return new SystemCheck(
        row.getObject("started_at", OffsetDateTime.class).toInstant(), tiers.expected(), answers);
  }

  private static String column(Tier tier) {
    return tier.name().toLowerCase(Locale.ROOT) + "_ms";
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }
}
