package io.claimbuoy.payersim;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.claimbuoy.payersim.application.FhirAnswerTest;
import io.claimbuoy.payersim.domain.AuthorizationReplyTest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@ContextConfiguration(initializers = PayersimServices.class)
@TestPropertySource(properties = "server.port=22481")
class AuthorizationIT {

  private static final String TRACE = "CB000000000000000007";

  @LocalServerPort private int port;

  private Mail mail;

  @BeforeEach
  void anotherMailbox() {
    mail = new Mail(port, "p" + UUID.randomUUID().toString().substring(0, 20));
  }

  @Test
  void theSameTraceHasTheSameNumber() {
    String first = x12(7, "ZZM0000001").body();
    String again = x12(8, "ZZM0000001").body();

    assertThat(first).contains("HCR*A1*ZZA", "TRN*2*" + TRACE);
    assertThat(number(again)).isEqualTo(number(first));
    assertThat(asked()).hasSize(1);
    assertThat(asked().getFirst())
        .containsEntry("route", "X12_278")
        .containsEntry("state", "APPROVED")
        .containsEntry("number", number(first))
        .containsEntry("services", "ZZ301 x 2, ZZ302 x 1");
  }

  @Test
  void whatWaitsIsDecidedAndSentWhenItsTimeIsAdvanced() {
    assertThat(x12(7, "ZZM0000013").body()).contains("HCR*A4~");
    assertThat(x12(8, "ZZM0000013").body()).contains("HCR*A4~");
    assertThat(asked().getFirst()).containsEntry("state", "PENDED");

    assertThat(mail.admin("advance", "{}").body()).isEqualTo("{\"answers\":1}");

    List<Map<String, Object>> offers = JsonPath.read(mail.get("/out").body(), "$.files");
    String pushed = mail.get("/out/" + offers.getFirst().get("id")).body();
    String fetched = x12(9, "ZZM0000013").body();
    assertThat(offers).hasSize(1);
    assertThat(pushed).contains("HCR*A1*ZZA", "TRN*2*" + TRACE);
    assertThat(number(fetched)).isEqualTo(number(pushed));
    assertThat(mail.admin("advance", "{}").body()).isEqualTo("{\"answers\":0}");
  }

  @ParameterizedTest
  @ValueSource(strings = {"submit", "inquire"})
  void theFhirRouteDecidesTheSame(String word) {
    HttpResponse<String> waits = fhir(word, FhirAnswerTest.question(TRACE, "ZZM0000013"), "");
    assertThat(waits.statusCode()).as(waits.body()).isEqualTo(200);
    assertThat(waits.headers().firstValue("Content-Type")).hasValue("application/fhir+json");
    assertThat(outcome(waits)).isEqualTo("queued");
    assertThat(JsonPath.<Integer>read(mail.admin("open", "{}").body(), "$.waitingAnswers"))
        .isEqualTo(1);

    assertThat(mail.admin("advance", "{}").body()).isEqualTo("{\"answers\":1}");

    HttpResponse<String> later = fhir(word, FhirAnswerTest.question(TRACE, "ZZM0000013"), "");
    assertThat(outcome(later)).isEqualTo("complete");
    assertThat(JsonPath.<String>read(later.body(), "$.entry[0].resource.preAuthRef"))
        .isEqualTo(asked().getFirst().get("number"));
    assertThat(asked().getFirst()).containsEntry("route", "FHIR");
    assertThat(JsonPath.<List<Object>>read(mail.get("/out").body(), "$.files")).isEmpty();
  }

  @Test
  void aSilentPayerAStrangerAndNonsenseGetNoAnswer() {
    assertThat(x12(7, "ZZM0000020").statusCode()).isEqualTo(504);
    assertThat(fhir("submit", FhirAnswerTest.question(TRACE, "ZZM0000020"), "").statusCode())
        .isEqualTo(504);
    assertThat(fhir("submit", FhirAnswerTest.question(TRACE, "ZZM0000001"), "x").statusCode())
        .isEqualTo(401);
    HttpResponse<String> nonsense = fhir("submit", "{}", "");
    assertThat(nonsense.statusCode()).isEqualTo(422);
    assertThat(JsonPath.<String>read(nonsense.body(), "$.resourceType"))
        .isEqualTo("OperationOutcome");
    assertThat(fhir("submit", " ".repeat(64 * 1024 + 1), "").statusCode()).isEqualTo(413);
    assertThat(asked()).isEmpty();
  }

  private HttpResponse<String> x12(int number, String member) {
    return mail.send(
        "POST",
        "/realtime",
        AuthorizationReplyTest.question(number, TRACE, member).getBytes(US_ASCII),
        Instant.now(),
        "");
  }

  private HttpResponse<String> fhir(String word, String body, String spoiledWith) {
    return mail.send(
        "POST", "/fhir/Claim/$" + word, body.getBytes(UTF_8), Instant.now(), spoiledWith);
  }

  private List<Map<String, Object>> asked() {
    return JsonPath.read(mail.admin("open", "{}").body(), "$.authorizations");
  }

  private static String outcome(HttpResponse<String> answer) {
    return JsonPath.read(answer.body(), "$.entry[0].resource.outcome");
  }

  private static String number(String answer) {
    int start = answer.indexOf("*ZZA") + 1;
    return answer.substring(start, answer.indexOf('~', start));
  }
}
