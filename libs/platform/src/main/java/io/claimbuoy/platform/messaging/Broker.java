package io.claimbuoy.platform.messaging;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

interface Broker {

  record Row(
      long seq,
      UUID id,
      UUID tenant,
      String destination,
      String key,
      String traceparent,
      int priority,
      String body) {}

  record Answers(Set<Long> sent, Map<Long, String> refused, Set<String> stopped) {

    Answers() {
      this(new HashSet<>(), new HashMap<>(), new HashSet<>());
    }
  }

  String channel();

  Answers send(List<Row> rows);

  void repair();
}
