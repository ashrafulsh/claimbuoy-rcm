package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.RemitLine.Clinic;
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

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import({Desk.class, RemitLine.class, RemitLine.Breaker.class, RoundTrips.class})
class DuplicateIT {

  @Autowired private RemitLine line;

  private Clinic clinic;

  @BeforeEach
  void readTheFirst() {
    clinic = line.open();
    line.read(clinic, RemitFile.of(7, "220", RemitFile.SIMPLE, RemitFile.TWO_LINES));
  }

  private UUID again(String paid, String[]... claims) {
    line.read(clinic, RemitFile.of(8, paid, claims));
    return (UUID) line.remittance(clinic).get("id");
  }

  @Test
  void theSameContentInANewInterchangeIsASuspect() {
    UUID second = again("220", RemitFile.SIMPLE, RemitFile.TWO_LINES);

    assertThat(line.states(clinic)).containsExactly("RELEASED", "DUPLICATE_SUSPECT");
    assertThat(line.told(clinic)).hasSize(4);
    String twin = line.call(clinic, "GET", "/" + second + "/twin", null, "POSTER").body();
    assertThat(twin).contains("\"sameClaims\":2", "\"claimCount\":2", "\"state\":\"RELEASED\"");
  }

  @Test
  void discardLeavesNoEvent() {
    UUID second = again("220", RemitFile.SIMPLE, RemitFile.TWO_LINES);

    assertThat(line.press(clinic, second, "discard").statusCode()).isEqualTo(200);

    assertThat(line.states(clinic)).containsExactly("RELEASED", "DISCARDED");
    assertThat(line.told(clinic)).hasSize(4);
    assertThat(line.press(clinic, second, "release").statusCode()).isEqualTo(409);
    assertThat(line.press(clinic, second, "discard").statusCode()).isEqualTo(409);
  }

  @Test
  void theSameTraceWithAnotherAmountIsASuspectToo() {
    again("80", RemitFile.SIMPLE);

    assertThat(line.states(clinic)).containsExactly("RELEASED", "DUPLICATE_SUSPECT");
  }

  @Test
  void aPersonSaysThatItIsAnotherPayment() {
    UUID second = again("80", RemitFile.SIMPLE);

    assertThat(
            line.call(clinic, "POST", "/" + second + "/release", "{\"reason\":\"x\"}", "POSTER")
                .statusCode())
        .isIn(400, 422);
    assertThat(line.press(clinic, second, "release").statusCode()).isEqualTo(200);
    line.untilSettled(clinic, (UUID) line.remittance(clinic).get("raw_file_id"));

    assertThat(line.states(clinic)).containsExactly("RELEASED", "RELEASED");
    assertThat(line.told(clinic)).hasSize(7);
    assertThat(
            line.rows(
                clinic,
                "select detail::text from audit_log where action = 'REMITTANCE_RELEASED' and outcome = 'OK'"))
        .hasSize(1);
  }

  @Test
  void twoPeopleReleaseItOnce() {
    UUID second = again("80", RemitFile.SIMPLE);

    List<Integer> answers =
        IntStream.range(0, 8)
            .parallel()
            .mapToObj(at -> line.press(clinic, second, "release").statusCode())
            .sorted()
            .toList();
    line.untilSettled(clinic, (UUID) line.remittance(clinic).get("raw_file_id"));

    assertThat(answers).containsExactly(200, 409, 409, 409, 409, 409, 409, 409);
    assertThat(line.told(clinic)).hasSize(7);
  }

  @Test
  void twoPaymentsWithOneNumberInOneFile() {
    line.read(
        clinic,
        RemitFile.file()
            .trace("ZZEFT9")
            .pays("80", RemitFile.claim("PCN5"))
            .pays("80", RemitFile.claim("PCN6"))
            .at(8));

    assertThat(line.states(clinic)).containsExactly("RELEASED", "RELEASED", "DUPLICATE_SUSPECT");
    Map<String, Object> last = line.remittance(clinic);
    assertThat(line.rows(clinic, "select place from remittance where id = ?", last.get("twin_id")))
        .containsExactly(Map.of("place", 1));
  }

  @Test
  void theSameNumberForAnotherPracticeIsAnotherPayment() {
    line.practice(clinic.office(), "9000000023");
    line.read(clinic, RemitFile.file().payee("9000000023").pays("80", RemitFile.SIMPLE).at(8));

    assertThat(line.states(clinic)).containsExactly("RELEASED", "RELEASED");
  }

  @Test
  void aSecondAdviceForAnUnknownPayeeIsFoundWhenItGetsItsPractice() {
    line.read(clinic, RemitFile.file().payee("").pays("80", RemitFile.SIMPLE).at(8));
    line.read(clinic, RemitFile.file().payee("").pays("80", RemitFile.SIMPLE).at(9));
    List<Map<String, Object>> held =
        line.rows(
            clinic, "select id, raw_file_id from remittance where state = 'HELD' order by id");
    assertThat(held).hasSize(2);
    for (Map<String, Object> one : held) {
      var answer =
          line.call(
              clinic,
              "POST",
              "/" + one.get("id") + "/assign",
              "{\"reason\":\"The payer left the number out\",\"practiceId\":\"%s\"}"
                  .formatted(clinic.practice()),
              "TENANT_ADMIN");
      assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
      line.untilSettled(clinic, (UUID) one.get("raw_file_id"));
    }

    assertThat(line.states(clinic)).containsExactly("RELEASED", "RELEASED", "DUPLICATE_SUSPECT");
  }
}
