package io.claimbuoy.payersim;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.claimbuoy.testkit.PartnerContract;
import java.net.http.HttpResponse;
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

  private static void follows(String schema, int status, HttpResponse<String> answer) {
    assertThat(answer.statusCode()).as(answer.body()).isEqualTo(status);
    assertThat(PartnerContract.faults(schema, answer.body())).isEmpty();
  }
}
