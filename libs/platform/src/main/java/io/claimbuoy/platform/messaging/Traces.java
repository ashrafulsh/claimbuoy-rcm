package io.claimbuoy.platform.messaging;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Traces {

  static final String HEADER = "traceparent";

  private final Tracer tracer;
  private final Propagator propagator;

  Traces(Tracer tracer, Propagator propagator) {
    this.tracer = tracer;
    this.propagator = propagator;
  }

  String current() {
    Span span = tracer.currentSpan();
    if (span == null) {
      return null;
    }
    Map<String, String> headers = new HashMap<>();
    propagator.inject(span.context(), headers, Map::put);
    return headers.get(HEADER);
  }

  void handling(String source, String consumer, Collection<String> parents, Runnable work) {
    Set<String> distinct = new HashSet<>(parents);
    List<Span> spans =
        distinct.stream().filter(parent -> parent != null).map(p -> begin(source, p)).toList();
    spans.forEach(span -> span.tag("messaging.consumer.group.name", consumer));
    Span shared = distinct.size() == 1 && spans.size() == 1 ? spans.getFirst() : null;
    try (Tracer.SpanInScope _ = tracer.withSpan(shared)) {
      work.run();
    } catch (RuntimeException failure) {
      spans.forEach(span -> span.tag("error.type", failure.getClass().getSimpleName()));
      throw failure;
    } finally {
      spans.forEach(Span::end);
    }
  }

  private Span begin(String source, String parent) {
    return propagator
        .extract(parent, (carrier, name) -> HEADER.equals(name) ? carrier : null)
        .kind(Span.Kind.CONSUMER)
        .name("process " + source)
        .tag("messaging.destination.name", source)
        .start();
  }
}
