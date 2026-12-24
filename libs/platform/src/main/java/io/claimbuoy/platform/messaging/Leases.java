package io.claimbuoy.platform.messaging;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class Leases {

  private static final Pattern TABLE = Pattern.compile("[a-z_]{1,60}");

  private final JdbcClient database;
  private final Clock clock;

  Leases(JdbcClient database, Clock clock) {
    this.database = database;
    this.clock = clock;
  }

  public boolean step(
      String table, UUID id, String expected, String next, UUID token, Duration lease) {
    if (!TABLE.matcher(table).matches()) {
      throw new IllegalArgumentException("not a table: " + table);
    }
    Instant now = clock.instant();
    return database
            .sql(
                """
                update %s
                   set state = :next, lease_token = :token, lease_until = :until
                 where id = :id and state = :expected
                   and (lease_until is null or lease_until < :now or lease_token = :token)
                """
                    .formatted(table))
            .param("next", next)
            .param("token", token)
            .param("until", Timestamp.from(now.plus(lease)))
            .param("id", id)
            .param("expected", expected)
            .param("now", Timestamp.from(now))
            .update()
        == 1;
  }
}
