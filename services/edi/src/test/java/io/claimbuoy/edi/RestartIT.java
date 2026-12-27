package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.RemitLine.Clinic;
import io.claimbuoy.edi.adapter.in.batch.RemitReading;
import io.claimbuoy.edi.application.RemitIntake;
import io.claimbuoy.testkit.RoundTrips;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import({Desk.class, RemitLine.class, RemitLine.Breaker.class, RoundTrips.class})
class RestartIT {

  private static final int CLAIMS = 5000;

  @Autowired private Desk desk;
  @Autowired private RemitLine line;
  @Autowired private RemitLine.Breaker breaker;
  @Autowired private RemitReading reading;
  @Autowired private RemitIntake intake;

  private Clinic clinic;

  @BeforeEach
  void open() {
    clinic = line.open();
  }

  private UUID payment() {
    return line.given(
        clinic,
        RemitFile.of(
            7,
            Integer.toString(CLAIMS * 80),
            IntStream.rangeClosed(1, CLAIMS)
                .mapToObj(at -> RemitFile.claim("PCN" + at))
                .toArray(String[][]::new)));
  }

  private void until(String sql, Object value) {
    org.awaitility.Awaitility.await()
        .atMost(java.time.Duration.ofSeconds(30))
        .until(() -> line.rows(clinic, sql).equals(List.of(Map.of("found", value))));
  }

  private void eachClaimIsToldOnce() {
    List<JsonNode> told = line.told(clinic);
    assertThat(told).hasSize(CLAIMS + 2);
    assertThat(told.getFirst().path("eventType").asString()).isEqualTo("RemittanceReceived");
    assertThat(told.getLast().path("eventType").asString()).isEqualTo("RemittanceCompleted");
    assertThat(told.subList(1, CLAIMS + 1))
        .extracting(one -> one.path("payload").path("position").asInt())
        .containsExactlyElementsOf(IntStream.rangeClosed(1, CLAIMS).boxed().toList());
    assertThat(
            told.subList(1, CLAIMS + 1).stream()
                .mapToLong(one -> one.path("payload").path("paidCents").asLong())
                .sum())
        .isEqualTo(CLAIMS * 8000L);
  }

  @Test
  void killWhileReading() {
    breaker.cutAt("add", 5);
    UUID file = payment();
    String tries =
        "select status as found from batch_job_execution_params p join batch_job_execution using (job_execution_id) where parameter_value = '"
            + file
            + "'";
    until(tries, "FAILED");
    assertThat(desk.count(clinic.office(), "remit_claim")).isEqualTo(4 * 500 - 1);
    assertThat(line.states(clinic)).containsExactly("READING");
    pretendItStillRuns(file, "now()");
    org.assertj.core.api.Assertions.assertThatIllegalStateException()
        .isThrownBy(() -> read(file))
        .withMessageContaining("another worker");
    pretendItStillRuns(file, "now() - interval '3 minutes'");

    read(file);
    read(file);
    line.untilSettled(clinic, file);

    assertThat(desk.count(clinic.office(), "remit_claim")).isEqualTo(CLAIMS);
    eachClaimIsToldOnce();
  }

  private void pretendItStillRuns(UUID file, String since) {
    desk.read(
        clinic.office(),
        () -> {
          for (String table : List.of("batch_job_execution", "batch_step_execution")) {
            line.change(
                "update "
                    + table
                    + " set status = 'STARTED', end_time = null, create_time = "
                    + since
                    + ", start_time = "
                    + since
                    + ", last_updated = "
                    + since
                    + " where job_execution_id = (select job_execution_id from batch_job_execution_params where parameter_value = '"
                    + file
                    + "')");
          }
          return null;
        });
  }

  private void read(UUID file) {
    Desk.inside(
        clinic.office().tenant(),
        () -> {
          reading.read(file);
          return null;
        });
  }

  @Test
  void killWhileReleasing() {
    breaker.cutAt("released", 4);
    payment();
    until("select release_position as found from remittance", 1500);
    UUID id = (UUID) line.remittance(clinic).get("id");
    assertThat(line.told(clinic)).hasSize(1501);

    Desk.inside(
        clinic.office().tenant(),
        () -> {
          intake.release(id);
          intake.release(id);
          return null;
        });

    assertThat(line.states(clinic)).containsExactly("RELEASED");
    eachClaimIsToldOnce();
  }
}
