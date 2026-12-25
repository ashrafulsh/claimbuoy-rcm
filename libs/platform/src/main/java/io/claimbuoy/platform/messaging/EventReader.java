package io.claimbuoy.platform.messaging;

import static java.util.stream.Collectors.toMap;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.ToIntFunction;

public interface EventReader {

  String name();

  Set<String> topics();

  void apply(List<Event> events);

  static <T> List<T> newest(
      List<Event> events,
      String type,
      Function<Event, T> state,
      Function<T, UUID> id,
      ToIntFunction<T> version) {
    return List.copyOf(
        events.stream()
            .filter(event -> event.eventType().equals(type))
            .map(state)
            .collect(
                toMap(
                    id,
                    Function.identity(),
                    BinaryOperator.maxBy(Comparator.comparingInt(version))))
            .values());
  }
}
