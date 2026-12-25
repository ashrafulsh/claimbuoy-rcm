package io.claimbuoy.insight.application;

import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
@NotAudited(because = "the start of the system check has the entry")
public class SearchCheck {

  private final CheckIndex index;
  private final Outbox outbox;

  SearchCheck(CheckIndex index, Outbox outbox) {
    this.index = index;
    this.outbox = outbox;
  }

  public void run(List<UUID> checkIds) {
    index.add(checkIds);
    outbox.publish(
        checkIds.stream()
            .map(
                id ->
                    new Message(
                        "cb.platform.check.v1",
                        "SystemCheckAnswered",
                        id,
                        null,
                        Map.of("checkId", id, "part", "SEARCH")))
            .toList());
  }
}
