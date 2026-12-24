package io.claimbuoy.platform.messaging;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

final class Housekeeping {

  static final Duration SENT_KEPT = Duration.ofDays(3);
  static final Duration HANDLED_KEPT = Duration.ofDays(45);

  private static final int SLICE = 5000;

  private final JdbcClient database;
  private final Clock clock;
  private final int slice;

  Housekeeping(JdbcClient database, Clock clock) {
    this(database, clock, SLICE);
  }

  Housekeeping(JdbcClient database, Clock clock, int slice) {
    this.database = database;
    this.clock = clock;
    this.slice = slice;
  }

  void tidy() {
    Instant now = clock.instant();
    inSlices(
        """
        delete from outbox
         where sent_at < :before
           and seq in (select seq from outbox where sent_at < :before
                        limit :slice for update skip locked)
        """,
        now.minus(SENT_KEPT));
    inSlices(
        """
        delete from inbox
         where received_at < :before
           and (consumer, event_id) in (select consumer, event_id from inbox
                                         where received_at < :before and state <> 'PARKED'
                                         limit :slice for update skip locked)
        """,
        now.minus(HANDLED_KEPT));
  }

  private void inSlices(String deletion, Instant before) {
    int gone;
    do {
      gone =
          database
              .sql(deletion)
              .param("before", Timestamp.from(before))
              .param("slice", slice)
              .update();
    } while (gone == slice);
  }
}
