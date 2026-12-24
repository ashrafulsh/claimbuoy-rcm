package io.claimbuoy.x12;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class LevelTracker {
  private static final Map<String, String> PARENT_OF =
      Map.of("22", "20", "23", "22", "21", "20", "19", "21", "PT", "19");

  private record Level(String id, String kind) {}

  private final Deque<Level> open = new ArrayDeque<>();
  private final Set<String> seen = new HashSet<>();

  boolean accepts(Segment level) {
    String id = level.text(1);
    String parent = level.text(2);
    String kind = level.text(3);
    if (id.isEmpty() || !seen.add(id)) {
      return false;
    }
    String wanted = PARENT_OF.get(kind);
    if (parent.isEmpty()) {
      open.clear();
    } else {
      while (!open.isEmpty() && !open.peek().id().equals(parent)) {
        open.pop();
      }
    }
    boolean fits =
        wanted == null ? parent.isEmpty() : !open.isEmpty() && open.peek().kind().equals(wanted);
    open.push(new Level(id, kind));
    return fits;
  }
}
