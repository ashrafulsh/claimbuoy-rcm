package io.claimbuoy.platform.messaging;

import java.util.List;
import java.util.Set;

public interface EventReader {

  String name();

  Set<String> topics();

  void apply(List<Event> events);
}
