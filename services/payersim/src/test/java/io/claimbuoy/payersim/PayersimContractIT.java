package io.claimbuoy.payersim;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.claimbuoy.payersim.domain.EligibilityReplyTest;
import io.claimbuoy.payersim.domain.StatusReplyTest;
import io.claimbuoy.testkit.PartnerContract;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@ContextConfiguration(initializers = PayersimServices.class)
@TestPropertySource(properties = "server.port=22481")
class PayersimContractIT {

  @LocalServerPort private int port;

  private Mail mail;

  @BeforeEach
  void anotherMailbox() {
    mail = new Mail(port, "p" + UUID.randomUUID().toString().substring(0, 20));
  }

  @Test
  void everyAnswerIsAsAgreed() {
    byte[] file = Mail.claims(7, "0001");
    follows("Standing", 200, mail.get("/in/status?isa=000000007"));
    follows("Receipt", 201, mail.put("a.837", file));
    follows("Receipt", 200, mail.put("a.837", file));
    follows("Standing", 200, mail.get("/in/status?name=a.837"));
    follows("Offers", 200, mail.get("/out"));
    mail.admin("advance", "{}");
    HttpResponse<String> offers = mail.get("/out");
    follows("Offers", 200, offers);
    String id = JsonPath.read(offers.body(), "$.files[0].id");
    assertThat(mail.get("/out/" + id).headers().firstValue("Content-Type"))
        .hasValue("application/octet-stream");
    assertThat(mail.post("/out/" + id + "/confirm").statusCode()).isEqualTo(204);
  }

  @Test
  void aQuestionIsAnsweredAtOnceAndSeenOnce() {
    byte[] question = EligibilityReplyTest.question(9, "ZZM0000001").getBytes(US_ASCII);

    HttpResponse<String> first = mail.send("POST", "/realtime", question, Instant.now(), "");
    HttpResponse<String> again = mail.send("POST", "/realtime", question, Instant.now(), "");

    assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
    assertThat(first.headers().firstValue("Content-Type")).hasValue("application/edi-x12");
    assertThat(first.body()).contains("EB*1**ZA~");
    assertThat(again.body()).contains("EB*1**ZA~");
    List<String> seen = JsonPath.read(mail.admin("open", "").body(), "$.files[*].name");
    assertThat(seen).containsExactly("270-000000009.txt");
  }

  @Test
  void aSilentPayerAndAStrangerGetNoAnswer() {
    byte[] question = EligibilityReplyTest.question(9, "ZZM0000020").getBytes(US_ASCII);

    assertThat(mail.send("POST", "/realtime", question, Instant.now(), "").statusCode())
        .isEqualTo(504);
    assertThat(mail.send("POST", "/realtime", question, Instant.now(), "x").statusCode())
        .isEqualTo(401);
    assertThat(
            mail.send("POST", "/realtime", Mail.claims(3, "0001"), Instant.now(), "").statusCode())
        .isEqualTo(422);
  }

  @Test
  void aClaimThatCameIsFoundAndOthersAreNot() {
    mail.put("a.837", Mail.oneClaim(7));
    String number = JsonPath.read(mail.admin("open", "{}").body(), "$.claims[0].payerRef");

    assertThat(status(9, "ZZM0000001").body())
        .contains("*HN*", "TRN*2*ZZT1~", "STC*ZZP1:ZZS02*", "REF*1K*" + number + "~");
    assertThat(status(10, "ZZM0000002").body()).contains("STC*ZZA3:ZZS01:IL*");
    assertThat(status(11, "ZZM0000020").statusCode()).isEqualTo(504);
    List<String> seen = JsonPath.read(mail.admin("open", "").body(), "$.files[*].name");
    assertThat(seen)
        .containsExactlyInAnyOrder(
            "a.837", "276-000000009.txt", "276-000000010.txt", "276-000000011.txt");
  }

  private HttpResponse<String> status(int number, String member) {
    return mail.send(
        "POST",
        "/realtime",
        StatusReplyTest.question(number, member).getBytes(US_ASCII),
        Instant.now(),
        "");
  }

  private static void follows(String schema, int status, HttpResponse<String> answer) {
    assertThat(answer.statusCode()).as(answer.body()).isEqualTo(status);
    assertThat(PartnerContract.faults(schema, answer.body())).isEmpty();
  }
}
