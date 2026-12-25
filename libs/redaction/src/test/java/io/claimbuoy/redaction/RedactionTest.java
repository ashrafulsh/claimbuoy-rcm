package io.claimbuoy.redaction;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.read.ListAppender;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

class RedactionTest {

  private static final List<String> PERSONAL =
      List.of(
          "Marlowe",
          "Quentin Marlowe",
          "ZZM1234567",
          "12-3456789",
          "123456789",
          "987-65-4321",
          "quentin.marlowe@example.test",
          "quentin.marlowe%40example.test",
          "1EG4-TE5-MK73",
          "1eg4te5mk73",
          "W123456789",
          "zzm1234567",
          "987 65 4321",
          "12 3456789",
          "5551234567",
          "555-123-4567",
          "patient_123456789",
          "NM1|IL|1|MARLOWE|QUENTIN||||MI|ZZM1234567",
          "NM1*IL*1*MARLOWE*QUENTIN****MI*ZZM1234567~",
          "DMG*D8*19700101*M~",
          "1 Harbour Lane");
  private static final String OWN = "io.claimbuoy.billing.Example";
  private static final String FOREIGN = "org.example.Library";

  private final LoggerContext context = new LoggerContext();
  private final ListAppender<ILoggingEvent> events = new ListAppender<>();
  private final SafeLogFormat format =
      new SafeLogFormat(new MockEnvironment().withProperty("spring.application.name", "billing"));

  @BeforeEach
  void listen() {
    context.setMDCAdapter(new LogbackMDCAdapter());
    events.setContext(context);
    events.start();
    context.getLogger("ROOT").addAppender(events);
  }

  static Stream<String> personal() {
    return PERSONAL.stream();
  }

  @ParameterizedTest
  @MethodSource("personal")
  void nothingPersonalLeavesByAnArgument(String value) {
    log(OWN).warn("patient {} is not found", value);

    assertThat(line()).doesNotContain(value).contains("patient *** is not found");
  }

  @ParameterizedTest
  @MethodSource("personal")
  void nothingPersonalLeavesByAField(String value) {
    log(OWN).atWarn().addKeyValue("patient", value).log("a patient is not found");

    assertThat(line()).doesNotContain(value).doesNotContain("\"patient\"");
  }

  @ParameterizedTest
  @MethodSource("personal")
  void nothingPersonalLeavesByAnException(String value) {
    log(OWN).error("saving failed", new IllegalStateException(value, new SQLException(value)));

    assertThat(line())
        .doesNotContain(value)
        .contains("java.lang.IllegalStateException", "caused by java.sql.SQLException");
  }

  @ParameterizedTest
  @MethodSource("personal")
  void nothingPersonalLeavesByTheContext(String value) {
    context.getMDCAdapter().put("patient", value);
    log(OWN).warn("a patient is not found");

    assertThat(line()).contains("a patient is not found").doesNotContain(value);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ZZM1234567",
        "12-3456789",
        "123456789",
        "987-65-4321",
        "quentin.marlowe@example.test",
        "quentin.marlowe%40example.test",
        "1EG4-TE5-MK73",
        "1eg4te5mk73",
        "W123456789",
        "zzm1234567",
        "987 65 4321",
        "12 3456789",
        "5551234567",
        "555-123-4567",
        "NM1|IL|1|MARLOWE|QUENTIN||||MI|ZZM1234567",
        "NM1*IL*1*MARLOWE*QUENTIN****MI*ZZM1234567~",
        "DMG*D8*19700101*M~"
      })
  void theLinesOfLibrariesAreMaskedByShape(String value) {
    log(FOREIGN).warn("cannot read [" + value + "] of {}", value);

    assertThat(line()).doesNotContain(value).contains("cannot read [***");
  }

  @Test
  void theQueryOfAnAddressStaysOutOfTheLinesOfLibraries() {
    log(FOREIGN).warn("GET /patients?name=Marlowe&born=1970-01-01 failed for id_123456789");

    assertThat(line())
        .contains("GET /patients?*** failed for id_***")
        .doesNotContain("Marlowe", "1970");
  }

  @Test
  void whatAnOperatorNeedsStays() {
    UUID id = UUID.fromString("a1234567-1234-4123-8123-b12345678901");
    UUID tenant = UUID.randomUUID();
    context.getMDCAdapter().put("traceId", "aa3cffd38a83b0a7a7be72926d95bd23");
    context.getMDCAdapter().put("tenant_id", tenant.toString());
    log(OWN)
        .atInfo()
        .addKeyValue("topic", "cb.billing.reference.v1")
        .addKeyValue("patients", List.of(List.of(id, id)))
        .log("{} of {} rows wait for {} since {}", 3, 500, id, Instant.EPOCH);

    assertThat(line())
        .startsWith("{\"time\":\"")
        .endsWith("}\n")
        .contains(
            "\"level\":\"INFO\"",
            "\"service\":\"billing\"",
            "\"message\":\"3 of 500 rows wait for " + id + " since 1970-01-01T00:00:00Z\"",
            "\"trace_id\":\"aa3cffd38a83b0a7a7be72926d95bd23\"",
            "\"tenant_id\":\"" + tenant + "\"",
            "\"patients\":\"[[" + id + ", " + id + "]]\"",
            "\"topic\":\"cb.billing.reference.v1\"");
  }

  @Test
  void theDatabaseStateOfAFailureStays() {
    log(FOREIGN).error("saving failed", new SQLException("Key (name)=(Marlowe)", "23505"));

    assertThat(line()).contains("java.sql.SQLException SQLSTATE 23505").doesNotContain("Marlowe");
  }

  @Test
  void aLineBreakCannotPretendToBeAnotherLine() {
    log(FOREIGN).warn("one\n{\"level\":\"ERROR\"}");

    assertThat(line().strip()).doesNotContain("\n").contains("one\\n");
  }

  private Logger log(String name) {
    return context.getLogger(name);
  }

  private String line() {
    return format.format(events.list.getLast());
  }
}
