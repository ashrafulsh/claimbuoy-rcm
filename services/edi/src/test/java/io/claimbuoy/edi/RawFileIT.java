package io.claimbuoy.edi;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.Files;
import io.claimbuoy.testkit.SignedTokens;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import(Desk.class)
class RawFileIT {

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final int MEGABYTE = 1024 * 1024;

  @LocalServerPort private int port;
  @Autowired private Desk desk;
  @Autowired private Files files;
  @Autowired private JdbcClient database;

  private Office office;
  private String token;

  @BeforeEach
  void openAnOffice() {
    office = desk.open();
    token = SignedTokens.LOCAL.person(office.tenant(), UUID.randomUUID(), "TENANT_ADMIN");
  }

  @Test
  void chunksAreCipherText() throws Exception {
    byte[] file = Desk.answer(7, "0001");
    upload(file);

    byte[] stored =
        desk.read(
            office,
            () ->
                database
                    .sql("select data from raw_chunk")
                    .query((row, number) -> row.getBytes(1))
                    .single());

    assertThat(new String(stored, ISO_8859_1)).doesNotContain("ISA").doesNotContain("PAYERSIM");
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, MEGABYTE, MEGABYTE + 1, 49 * MEGABYTE})
  void contentIsByteEqual(int size) throws Exception {
    byte[] file = new byte[size];
    new Random(size).nextBytes(file);

    HttpResponse<byte[]> answer = content(upload(file), token);

    assertThat(answer.statusCode()).isEqualTo(200);
    assertThat(StubPartner.sha256(answer.body())).isEqualTo(StubPartner.sha256(file));
    assertThat(answer.body()).hasSize(size);
  }

  @Test
  void aFileIsNeverShownAsAPage() throws Exception {
    UUID id = upload("<script>alert(1)</script>".getBytes());

    HttpResponse<byte[]> answer = content(id, token);

    assertThat(answer.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/plain");
    assertThat(answer.headers().firstValue("Content-Disposition").orElseThrow())
        .startsWith("attachment");
    assertThat(answer.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
  }

  @Test
  void contentNeedsAllPracticesAndIsRecorded() throws Exception {
    UUID id = upload(Desk.answer(7, "0001"));
    String limited =
        SignedTokens.LOCAL.person(office.tenant(), UUID.randomUUID(), false, "TENANT_ADMIN");

    HttpResponse<byte[]> refused = content(id, limited);
    long before = reads();
    content(id, token);

    assertThat(refused.statusCode()).isEqualTo(403);
    assertThat(new String(refused.body())).contains("all-practices-needed");
    assertThat(reads()).isEqualTo(before + 1);
  }

  @Test
  void aStrangerFindsNoFile() throws Exception {
    UUID id = upload(Desk.answer(7, "0001"));
    Office other = desk.open();
    String stranger = SignedTokens.LOCAL.person(other.tenant(), UUID.randomUUID(), "TENANT_ADMIN");

    assertThat(content(id, stranger).statusCode()).isEqualTo(404);
    assertThat(send("GET", "/files/" + id, new byte[0], stranger).statusCode()).isEqualTo(404);
  }

  @Test
  void moreThanFiftyMegabytesAreRefused() throws Exception {
    HttpResponse<byte[]> answer =
        send(
            "POST",
            "/files?name=a.txt&partnerId=" + office.partner(),
            new byte[50 * MEGABYTE + 1],
            token);

    assertThat(answer.statusCode()).isEqualTo(413);
    assertThat(desk.count(office, "raw_file")).isZero();
    assertThat(desk.count(office, "raw_chunk")).isZero();
  }

  private long reads() {
    return desk.read(
        office,
        () ->
            database
                .sql(
                    "select count(*) from audit_log where action = 'FILE_CONTENT_READ' and outcome = 'OK'")
                .query(Long.class)
                .single());
  }

  private UUID upload(byte[] content) throws IOException, InterruptedException {
    HttpResponse<byte[]> answer =
        send("POST", "/files?name=a.txt&partnerId=" + office.partner(), content, token);
    assertThat(answer.statusCode()).as(new String(answer.body())).isEqualTo(200);
    return UUID.fromString(JsonMapper.shared().readTree(answer.body()).path("id").asString());
  }

  private HttpResponse<byte[]> content(UUID id, String who)
      throws IOException, InterruptedException {
    return send("GET", "/files/" + id + "/content", new byte[0], who);
  }

  private HttpResponse<byte[]> send(String method, String path, byte[] body, String who)
      throws IOException, InterruptedException {
    return HTTP.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/edi/v1" + path))
            .header("Authorization", "Bearer " + who)
            .header("Content-Type", "application/octet-stream")
            .method(method, BodyPublishers.ofByteArray(body))
            .build(),
        BodyHandlers.ofByteArray());
  }
}
