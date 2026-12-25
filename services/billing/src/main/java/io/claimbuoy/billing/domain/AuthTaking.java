package io.claimbuoy.billing.domain;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record AuthTaking(List<UUID> ofLines, Map<UUID, Integer> units) {

  public record Wanted(String code, int units) {}

  public record Open(UUID line, String code, int left, Days valid) {
    private LocalDate end() {
      return valid.last() == null ? LocalDate.MAX : valid.last();
    }
  }

  public AuthTaking {
    if (units.values().stream().anyMatch(one -> one < 1)) {
      throw new IllegalArgumentException("at least one unit is taken or given back");
    }
    ofLines = Collections.unmodifiableList(new ArrayList<>(ofLines));
    units = Map.copyOf(units);
  }

  public static AuthTaking of(LocalDate day, List<Wanted> lines, List<Open> granted) {
    List<Open> known =
        granted.stream()
            .filter(one -> one.valid().contains(day))
            .sorted(Comparator.comparing(Open::end).thenComparing(Open::line))
            .toList();
    Map<UUID, Integer> taken = new HashMap<>();
    List<UUID> ofLines = new ArrayList<>();
    for (Wanted line : lines) {
      UUID found =
          known.stream()
              .filter(one -> one.code().equals(line.code()))
              .filter(one -> one.left() - taken.getOrDefault(one.line(), 0) >= line.units())
              .map(Open::line)
              .findFirst()
              .orElse(null);
      ofLines.add(found);
      if (found != null) {
        taken.merge(found, line.units(), Integer::sum);
      }
    }
    return new AuthTaking(ofLines, taken);
  }
}
