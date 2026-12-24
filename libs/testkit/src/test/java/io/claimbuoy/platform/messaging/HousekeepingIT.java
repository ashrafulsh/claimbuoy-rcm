package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.LOST;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class HousekeepingIT extends MessagingTest {

  private static final Duration MINUTE = Duration.ofMinutes(1);

  @Autowired private RelayDatabase relayDatabase;
  @Autowired private Clock clock;

  @Test
  void sentRowsLeaveAfterThreeDaysAndWaitingOnesStay() {
    relays.stop();
    List<UUID> rows = publish(Effects.numbered(LOST, UUID.randomUUID(), 9));
    Instant now = clock.instant();
    rows.subList(0, 7).forEach(row -> sent(row, now.minus(Housekeeping.SENT_KEPT).minus(MINUTE)));
    sent(rows.get(7), now.minus(Housekeeping.SENT_KEPT).plus(MINUTE));

    new Housekeeping(relayDatabase.client(), clock, 2).tidy();

    assertThat(left("select id from outbox where id = any(?) order by seq", rows))
        .containsExactly(rows.get(7), rows.get(8));
  }

  @Test
  void handledMessagesLeaveAfterFortyFiveDaysAndParkedOnesStay() {
    Instant now = clock.instant();
    Instant old = now.minus(Housekeeping.HANDLED_KEPT).minus(MINUTE);
    UUID done = received("DONE", old);
    UUID discarded = received("DISCARDED", old);
    UUID replayed = received("REPLAYED", old);
    UUID parked = received("PARKED", old);
    UUID young = received("DONE", now.minus(Housekeeping.HANDLED_KEPT).plus(MINUTE));

    new Housekeeping(relayDatabase.client(), clock, 2).tidy();

    assertThat(
            left(
                "select event_id from inbox where event_id = any(?)",
                List.of(done, discarded, replayed, parked, young)))
        .containsExactlyInAnyOrder(parked, young);
  }

  private void sent(UUID row, Instant moment) {
    relayDatabase
        .client()
        .sql("update outbox set sent_at = ? where id = ?")
        .params(Timestamp.from(moment), row)
        .update();
  }

  private UUID received(String state, Instant moment) {
    UUID event = UUID.randomUUID();
    effects.in(
        Effects.TENANT,
        () ->
            database
                .sql(
                    """
                    insert into inbox
                      (consumer, event_id, tenant_id, parked_key, source, state, received_at,
                       kept_partition, kept_offset)
                    values ('old', ?, ?, ?, 'nowhere', ?, ?, 0, 0)
                    """)
                .params(event, Effects.TENANT, "old:" + event, state, Timestamp.from(moment))
                .update());
    return event;
  }

  private List<UUID> left(String query, List<UUID> rows) {
    return effects.in(
        Effects.TENANT,
        () -> database.sql(query).param(rows.toArray(UUID[]::new)).query(UUID.class).list());
  }
}
