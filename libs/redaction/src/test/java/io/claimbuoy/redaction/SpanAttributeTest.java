package io.claimbuoy.redaction;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.tracing.otel.bridge.CompositeSpanExporter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SpanAttributeTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ZZM1234567",
        "12-3456789",
        "quentin.marlowe@example.test",
        "NM1*IL*1*MARLOWE*QUENTIN****MI*ZZM1234567~",
        "Marlowe"
      })
  void nothingPersonalLeavesWithASpan(String value) {
    Kept kept = new Kept();
    SdkTracerProvider provider =
        SdkTracerProvider.builder()
            .addSpanProcessor(
                SimpleSpanProcessor.create(
                    new CompositeSpanExporter(
                        List.of(kept),
                        List.of(),
                        List.of(),
                        List.of(new RedactionAutoConfiguration().spansWithoutPersonalData()))))
            .build();
    Span span = provider.get("test").spanBuilder("http get /patients").startSpan();
    span.setAttribute("http.url", "/patients?name=" + value);
    span.setAttribute("patient", value);
    span.setAttribute("uri", "/patients/{id}");
    span.setAttribute("status", 500);
    span.recordException(new IllegalStateException(value));
    span.setStatus(StatusCode.ERROR, value);
    span.end();
    provider.close();

    SpanData sent = kept.spans.getFirst();
    assertThat(sent.getAttributes() + " " + sent.getEvents() + " " + sent.getStatus())
        .doesNotContain(value)
        .contains("/patients/{id}", "500", "ERROR");
    assertThat(sent.getName()).isEqualTo("http get /patients");
    assertThat(sent.getTraceId()).isEqualTo(span.getSpanContext().getTraceId());
  }

  private static final class Kept implements SpanExporter {

    private final List<SpanData> spans = new ArrayList<>();

    @Override
    public CompletableResultCode export(Collection<SpanData> batch) {
      spans.addAll(batch);
      return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode flush() {
      return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode shutdown() {
      return CompletableResultCode.ofSuccess();
    }
  }
}
