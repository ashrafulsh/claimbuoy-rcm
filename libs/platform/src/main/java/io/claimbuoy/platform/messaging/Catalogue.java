package io.claimbuoy.platform.messaging;

import static java.util.stream.Collectors.toMap;

import io.claimbuoy.platform.Contracts;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.springframework.boot.convert.DurationStyle;

final class Catalogue {

  record Topic(
      String name,
      String owner,
      Set<String> writers,
      Set<String> readers,
      Duration kept,
      int largestBytes,
      Set<String> types) {

    static final String DEAD = ".dlt";

    boolean isCompacted() {
      return kept == null;
    }

    String dead() {
      return name + DEAD;
    }
  }

  record Queue(String name, String writer, String reader, Retry retry, Set<String> types) {

    static final String DEAD = ".dead";

    String dead() {
      return name + DEAD;
    }
  }

  record Retry(int times, Duration first, Duration longest) {}

  private static final int MEGABYTE = 1024 * 1024;

  private final Map<String, Topic> topics;
  private final Map<String, Queue> queues;

  Catalogue(Collection<Topic> topics, Collection<Queue> queues) {
    this.topics = topics.stream().collect(toMap(Topic::name, Function.identity()));
    this.queues = queues.stream().collect(toMap(Queue::name, Function.identity()));
  }

  static Catalogue load() {
    Map<String, List<Map<String, Object>>> file = Contracts.read("messages.yaml");
    return new Catalogue(
        file.get("topics").stream().map(Catalogue::topic).toList(),
        file.get("queues").stream().map(Catalogue::queue).toList());
  }

  Collection<Topic> topics() {
    return topics.values();
  }

  Collection<Queue> queues() {
    return queues.values();
  }

  Topic topic(String name) {
    return known(topics.get(name), name);
  }

  Queue queue(String name) {
    return known(queues.get(name), name);
  }

  private static <T> T known(T found, String name) {
    if (found == null) {
      throw new IllegalArgumentException(name + " is not in contracts/messages.yaml");
    }
    return found;
  }

  private static Topic topic(Map<String, Object> entry) {
    String owner = text(entry, "owner");
    String kept = text(entry, "kept");
    return new Topic(
        text(entry, "name"),
        owner,
        entry.containsKey("writers") ? set(entry, "writers") : Set.of(owner),
        set(entry, "readers"),
        kept.equals("compacted") ? null : duration(kept),
        (int) entry.get("megabytes") * MEGABYTE,
        set(entry, "events"));
  }

  @SuppressWarnings("unchecked")
  private static Queue queue(Map<String, Object> entry) {
    Map<String, Object> retry = (Map<String, Object>) entry.get("retry");
    return new Queue(
        text(entry, "name"),
        text(entry, "writer"),
        text(entry, "reader"),
        retry == null
            ? null
            : new Retry(
                (int) retry.get("times"),
                duration(text(retry, "first")),
                duration(text(retry, "longest"))),
        set(entry, "jobs"));
  }

  private static Duration duration(String text) {
    return DurationStyle.SIMPLE.parse(text);
  }

  private static String text(Map<String, Object> entry, String name) {
    return (String) entry.get(name);
  }

  @SuppressWarnings("unchecked")
  private static Set<String> set(Map<String, Object> entry, String name) {
    return Set.copyOf((List<String>) entry.get(name));
  }
}
