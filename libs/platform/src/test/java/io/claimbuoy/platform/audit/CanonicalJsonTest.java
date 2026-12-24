package io.claimbuoy.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CanonicalJsonTest {

  private static final JsonMapper JSON = JsonMapper.shared();

  @Test
  void keysAreSortedAndNothingIsBetweenThem() {
    Map<String, Object> entry = new LinkedHashMap<>();
    entry.put("seq", 7);
    entry.put("detail", Map.of("roles", List.of("BILLER", "CODER"), "count", 2));
    entry.put("actor_id", null);
    entry.put("Zulu", true);

    assertThat(CanonicalJson.of(entry))
        .isEqualTo(
            """
            {"Zulu":true,"actor_id":null,"detail":{"count":2,"roles":["BILLER","CODER"]},"seq":7}""");
  }

  @Test
  void instantsAreInUtcWithMicroseconds() {
    assertThat(CanonicalJson.of(Instant.parse("2026-12-24T09:15:01.250001999Z")))
        .isEqualTo("\"2026-12-24T09:15:01.250001Z\"");
    assertThat(CanonicalJson.of(Instant.parse("2026-12-24T09:15:00Z")))
        .isEqualTo("\"2026-12-24T09:15:00.000000Z\"");
  }

  @Test
  void oneNumberHasOneSpelling() {
    assertThat(CanonicalJson.of(List.of(10, 10L, new BigDecimal("10.00"), new BigDecimal("1E+1"))))
        .isEqualTo("[10,10,10,10]");
    assertThat(CanonicalJson.of(new BigDecimal("-0.0500"))).isEqualTo("-0.05");
    assertThat(CanonicalJson.of(new BigDecimal("0.00"))).isEqualTo("0");
  }

  @Test
  void textKeepsItsLettersAndHidesOnlyWhatJsonMustHide() {
    assertThat(CanonicalJson.of("Zoë \"Straße\" 東京 🙂 \\ / <é>\n\t\b\f\r\u0001\u007f"))
        .isEqualTo("\"Zoë \\\"Straße\\\" 東京 🙂 \\\\ / <é>\\n\\t\\b\\f\\r\\u0001\u007f\"");
  }

  @Test
  void namesThatOnlyLookTheSameStayDifferent() {
    assertThat(CanonicalJson.of("Zo\u00eb")).isNotEqualTo(CanonicalJson.of("Zoe\u0308"));
  }

  @Test
  void theObjectAndTheStoredTextGiveTheSameBytes() {
    Map<String, Object> entry =
        Map.of(
            "name", "O'Brien \u2028 \"Q\" 🙂",
            "amount", new BigDecimal("1200.50"),
            "list", List.of("b", "a"),
            "empty", Map.of(),
            "none", List.of());

    Object stored = JSON.readValue(JSON.writeValueAsString(entry), Object.class);

    assertThat(CanonicalJson.of(stored)).isEqualTo(CanonicalJson.of(entry));
  }

  @Test
  void whatHasNoSingleSpellingIsRefused() {
    for (Object value : new Object[] {Double.NaN, new Object(), new BigDecimal("1E+999999999")}) {
      assertThatThrownBy(() -> CanonicalJson.of(value))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void aHalfLetterIsReplacedLikeInTheDatabase() {
    assertThat(CanonicalJson.of("a\ud800b")).isEqualTo("\"a?b\"");
  }
}
