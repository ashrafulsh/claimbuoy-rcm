package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.FACTS;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.postgresql.core.BaseConnection;
import org.springframework.beans.factory.annotation.Autowired;

class InboxReturningIT extends MessagingTest {

  @Autowired private Inbox inbox;
  @Autowired private DataSource source;

  @Test
  void theInboxKnowsExactlyWhatIsNew() throws SQLException {
    try (Connection connection = source.getConnection()) {
      assertThat(
              connection
                  .unwrap(BaseConnection.class)
                  .getQueryExecutor()
                  .isReWriteBatchedInsertsEnabled())
          .isTrue();
    }
    String reader = "returning-" + UUID.randomUUID();
    List<UUID> ids = Stream.generate(UUID::randomUUID).limit(500).toList();
    Set<UUID> seen = Set.copyOf(ids.subList(100, 233));

    assertThat(take(reader, List.copyOf(seen))).isEqualTo(seen);

    Set<UUID> fresh = new HashSet<>(ids);
    fresh.removeAll(seen);
    assertThat(take(reader, ids)).isEqualTo(fresh);
    assertThat(take(reader, ids)).isEmpty();
  }

  private Set<UUID> take(String reader, List<UUID> ids) {
    List<Inbox.Entry> entries =
        ids.stream()
            .map(
                id -> new Inbox.Entry(id, Effects.TENANT + ":" + id, FACTS, ProbeApplication.NOTED))
            .toList();
    return effects.in(Effects.TENANT, () -> inbox.take(reader, entries).fresh());
  }
}
