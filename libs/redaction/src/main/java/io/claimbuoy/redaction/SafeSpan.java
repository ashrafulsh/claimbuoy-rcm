package io.claimbuoy.redaction;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.sdk.trace.data.DelegatingSpanData;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import java.util.List;
import java.util.Set;

final class SafeSpan extends DelegatingSpanData {

  private static final Set<String> SHOWN =
      Set.of(
          "client.name",
          "error.type",
          "exception",
          "http.route",
          "messaging.consumer.group.name",
          "messaging.destination.name",
          "method",
          "outcome",
          "spring.cloud.gateway.route.id",
          "status",
          "uri");

  SafeSpan(SpanData span) {
    super(span);
  }

  @Override
  public String getName() {
    return Masks.masked(super.getName());
  }

  @Override
  public Attributes getAttributes() {
    AttributesBuilder shown = Attributes.builder();
    super.getAttributes()
        .forEach(
            (key, value) -> {
              if (SHOWN.contains(key.getKey())) {
                shown.put(
                    AttributeKey.stringKey(key.getKey()), Masks.masked(String.valueOf(value)));
              }
            });
    return shown.build();
  }

  @Override
  public List<EventData> getEvents() {
    return List.of();
  }

  @Override
  public StatusData getStatus() {
    return StatusData.create(super.getStatus().getStatusCode(), "");
  }
}
