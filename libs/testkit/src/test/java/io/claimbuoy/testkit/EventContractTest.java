package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EventContractTest {

  private static final String TOPIC = "cb.billing.reference.v1";
  private static final String EVENT =
      """
      {"eventId":"01943000-0000-7000-8000-000000000001","eventType":"TenantChanged",
       "schemaVersion":1,"occurredAt":"2026-12-24T10:00:00Z",
       "tenantId":"01943000-0000-7000-8000-000000000002",
       "payload":{"status":"ACTIVE","version":3}}
      """;

  @Test
  void anEventAsWrittenDownHasNoFault() {
    assertThat(EventContract.faults(TOPIC, EVENT)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        "\"version\":3|\"version\":\"3\"",
        "\"status\":\"ACTIVE\",|",
        "\"version\":3|\"version\":3,\"taxId\":\"x\"",
        "\"ACTIVE\"|\"GONE\"",
        "2026-12-24T10:00:00Z|yesterday",
        "\"schemaVersion\":1|\"schemaVersion\":2",
        "TenantChanged|TenantForgotten",
        "\"tenantId\":\"01943000-0000-7000-8000-000000000002\",|"
      })
  void everyDepartureIsFound(String text, String other) {
    assertThat(EventContract.faults(TOPIC, EVENT.replace(text, other == null ? "" : other)))
        .isNotEmpty();
  }
}
