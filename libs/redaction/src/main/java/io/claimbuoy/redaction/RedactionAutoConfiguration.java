package io.claimbuoy.redaction;

import io.micrometer.tracing.exporter.SpanFilter;
import io.micrometer.tracing.otel.bridge.OtelFinishedSpan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnClass({SpanFilter.class, OtelFinishedSpan.class})
class RedactionAutoConfiguration {

  @Bean
  SpanFilter spansWithoutPersonalData() {
    return span -> OtelFinishedSpan.fromOtel(new SafeSpan(OtelFinishedSpan.toOtel(span)));
  }
}
