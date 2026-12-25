package io.claimbuoy.payersim;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.claimbuoy.payersim.application.Signature;
import java.io.IOException;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = PayersimServices.class)
class PayersimPutIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;

  private Mail mail;

  @BeforeEach
  void anotherMailbox() {
    mail = new Mail(port, "p" + UUID.randomUUID().toString().substring(0, 20));
  }

  @Test
  void sameFileTwiceFirstReceipt() {
    byte[] file = Mail.claims(7, "0001");

    HttpResponse<String> first = mail.put("a.837", file);
    HttpResponse<String> second = mail.put("a.837", file);

    assertThat(first.statusCode()).isEqualTo(201);
    assertThat(first.headers().firstValue("X-CB-Replayed")).isEmpty();
    assertThat(second.statusCode()).isEqualTo(200);
    assertThat(second.headers().firstValue("X-CB-Replayed")).hasValue("true");
    assertThat(second.body()).isEqualTo(first.body());
    assertThat(JsonPath.<String>read(first.body(), "$.sha256")).isEqualTo(Signature.sha256(file));
    assertThat(stored()).isEqualTo(1);
  }

  @Test
  void otherBytesSameNumber409() {
    mail.put("a.837", Mail.claims(7, "0001"));

    HttpResponse<String> other = mail.put("b.837", Mail.claims(7, "0002"));

    assertThat(other.statusCode()).isEqualTo(409);
    assertThat(other.body()).contains("control-number-reused");
    assertThat(stored()).isEqualTo(1);
  }

  @Test
  void overlappingCallsStoreOnce() {
    byte[] file = Mail.claims(9, "0001");

    List<CompletableFuture<HttpResponse<String>>> calls =
        IntStream.range(0, 10)
            .mapToObj(call -> CompletableFuture.supplyAsync(() -> mail.put("a.837", file)))
            .toList();
    List<HttpResponse<String>> answers = calls.stream().map(CompletableFuture::join).toList();

    assertThat(answers)
        .extracting(HttpResponse::statusCode)
        .containsOnlyOnce(201)
        .containsOnly(200, 201);
    assertThat(answers).extracting(HttpResponse::body).containsOnly(answers.getFirst().body());
    assertThat(stored()).isEqualTo(1);
  }

  @Test
  void aSenderMayUseTheNumberOfAnother() {
    byte[] own = Mail.claims(7, "0001");
    byte[] other =
        new String(own, StandardCharsets.US_ASCII)
            .replace("CLAIMBUOY      ", "SOMEBODY       ")
            .getBytes(StandardCharsets.US_ASCII);

    assertThat(mail.put("a.837", own).statusCode()).isEqualTo(201);
    assertThat(mail.put("b.837", other).statusCode()).isEqualTo(201);
  }

  @Test
  void whatIsNoFileIsRefused() {
    assertThat(mail.put("a.837", "nothing".getBytes(StandardCharsets.US_ASCII)).statusCode())
        .isEqualTo(422);
    assertThat(mail.put("a.837", new byte[20 * 1024 * 1024 + 1]).statusCode()).isEqualTo(413);
    assertThat(stored()).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"..%2F..%2Fetc%2Fpasswd", "a%0Ab", "a%20b"})
  void strangeNamesAreRefused(String name) {
    assertThat(mail.put(name, Mail.claims(7, "0001")).statusCode()).isEqualTo(400);
  }

  @Test
  void saysWhetherItHasAFile() {
    byte[] file = Mail.claims(7, "0001");
    assertThat(mail.get("/in/status?isa=000000007").body())
        .isEqualTo("{\"state\":\"NOT_RECEIVED\"}");

    mail.put("a.837", file);

    for (String question : List.of("isa=000000007", "name=a.837")) {
      String standing = mail.get("/in/status?" + question).body();
      assertThat(JsonPath.<String>read(standing, "$.state")).isEqualTo("RECEIVED");
      assertThat(JsonPath.<String>read(standing, "$.receipt.sha256"))
          .isEqualTo(Signature.sha256(file));
      assertThat(JsonPath.<Integer>read(standing, "$.receipt.controlNumber")).isEqualTo(7);
    }
    assertThat(mail.get("/in/status").statusCode()).isEqualTo(400);
    assertThat(mail.get("/in/status?isa=x").statusCode()).isEqualTo(400);
  }

  @Test
  void saysThatAFileIsStillArriving() throws IOException {
    try (Socket slow = new Socket("127.0.0.1", port)) {
      slow.getOutputStream()
          .write(
              ("PUT /mailbox/%s/in/a.837 HTTP/1.1\r\nHost: x\r\nContent-Length: 500\r\n\r\nISA*00"
                      .formatted(mail.partner()))
                  .getBytes(StandardCharsets.US_ASCII));
      slow.getOutputStream().flush();

      Awaitility.await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(
              () ->
                  assertThat(mail.get("/in/status?isa=7").body())
                      .isEqualTo("{\"state\":\"RECEIVING\"}"));
    }
    Awaitility.await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () ->
                assertThat(mail.get("/in/status?isa=7").body())
                    .isEqualTo("{\"state\":\"NOT_RECEIVED\"}"));
  }

  @Test
  void onlyTheSignedCallIsAnswered() {
    byte[] file = Mail.claims(7, "0001");
    Instant now = Instant.now();

    assertThat(mail.send("PUT", "/in/a.837", file, now, "0").statusCode()).isEqualTo(401);
    assertThat(mail.send("PUT", "/in/a.837", file, now.minusSeconds(330), "").statusCode())
        .isEqualTo(401);
    assertThat(mail.send("PUT", "/in/a.837", file, now.plusSeconds(330), "").statusCode())
        .isEqualTo(401);
    assertThat(Mail.plain(mail.request("/mailbox/" + mail.partner() + "/out")).statusCode())
        .isEqualTo(401);
    assertThat(stored()).isZero();
    assertThat(mail.send("PUT", "/in/a.837", file, now.minusSeconds(270), "").statusCode())
        .isEqualTo(201);
  }

  private long stored() {
    return database
        .sql("select count(*) from sim_file where partner = ? and direction = 'IN'")
        .param(mail.partner())
        .query(Long.class)
        .single();
  }
}
