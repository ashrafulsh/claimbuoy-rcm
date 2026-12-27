package io.claimbuoy.x12;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class LevelTracker {
  static final Map<String, Set<String>> OF_CLAIMS =
      Map.of(
          "22", Set.of("20"),
          "23", Set.of("22"),
          "21", Set.of("20"),
          "19", Set.of("21"),
          "PT", Set.of("19"));
  static final Map<String, Set<String>> OF_ELIGIBILITY =
      Map.of("21", Set.of("20"), "22", Set.of("21"), "23", Set.of("22"));
  static final Map<String, Set<String>> OF_AUTHORIZATIONS =
      Map.of(
          "21", Set.of("20"),
          "22", Set.of("21"),
          "23", Set.of("22"),
          "EV", Set.of("22", "23"),
          "SS", Set.of("EV"));

  static final Map<String, Set<String>> OF_STATUS =
      Map.of("21", Set.of("20"), "19", Set.of("21"), "22", Set.of("19"), "23", Set.of("22"));

  private record Level(String id, String kind) {}

  private final Map<String, Set<String>> parentOf;
  private final Deque<Level> open = new ArrayDeque<>();
  private final Set<String> seen = new HashSet<>();

  LevelTracker(Map<String, Set<String>> parentOf) {
    this.parentOf = parentOf;
  }

  boolean accepts(Segment level) {
    String id = level.text(1);
    String parent = level.text(2);
    String kind = level.text(3);
    if (id.isEmpty() || !seen.add(id)) {
      return false;
    }
    Set<String> wanted = parentOf.get(kind);
    if (parent.isEmpty()) {
      open.clear();
    } else {
      while (!open.isEmpty() && !open.peek().id().equals(parent)) {
        open.pop();
      }
    }
    boolean fits =
        wanted == null ? parent.isEmpty() : !open.isEmpty() && wanted.contains(open.peek().kind());
    open.push(new Level(id, kind));
    return fits;
  }
}
