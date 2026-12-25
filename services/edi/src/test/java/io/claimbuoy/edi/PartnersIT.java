package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.testkit.SignedTokens;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import(Desk.class)
class PartnersIT {

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @LocalServerPort private int port;
  @Autowired private Desk desk;
  @Autowired private JdbcClient database;

  private Office office;
  private String token;

  @BeforeEach
  void openAnOffice() {
    office = desk.open();
    token = SignedTokens.LOCAL.person(office.tenant(), UUID.randomUUID(), "TENANT_ADMIN");
  }

  @Test
  void theKeyIsNeverShownAndIsStoredSealed() throws Exception {
    HttpResponse<String> added = add(Desk.address("other"));
    HttpResponse<String> read = send("GET", "/partners/" + id(added), null, "");

    assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
    assertThat(added.body() + read.body())
        .doesNotContain(StubPartner.SECRET)
        .doesNotContain("secret");
    long open =
        desk.read(
            office,
            () ->
                database
                    .sql("select count(*) from partner where position(?::bytea in secret_enc) > 0")
                    .param(StubPartner.SECRET.getBytes())
                    .query(Long.class)
                    .single());
    assertThat(open).isZero();
    assertThat(audited()).doesNotContain(StubPartner.SECRET).contains("\"name\"");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://169.254.169.254/latest",
        "http://localhost:21420/mailbox/x",
        "file:///etc/passwd",
        "http://127.0.0.1@evil.example/mailbox/x",
        "HERE@evil.example/x",
        "HERE/mailbox/../sim/admin",
        "HERE/mailbox/x?y=1",
        "HERE/mailbox/x#y",
        "not an address"
      })
  void onlyListedAddressesAreCalled(String address) throws Exception {
    HttpResponse<String> answer = add(address.replace("HERE", StubPartner.LOCAL.origin()));

    assertThat(answer.statusCode()).isEqualTo(422);
    assertThat(answer.body()).contains("#/address").doesNotContain("#/secret");
  }

  @Test
  void aRedirectIsNotFollowed() throws Exception {
    HttpResponse<String> added = add(StubPartner.LOCAL.origin() + "/elsewhere/x");

    JsonNode tested = test(id(added));

    assertThat(tested.path("reached").asBoolean()).isFalse();
    assertThat(tested.path("trouble").asString()).isEqualTo("the partner refused with 302");
    assertThat(StubPartner.LOCAL.mailbox("secret").calls).isEmpty();
  }

  @Test
  void theTestSaysWhetherThePartnerAnswers() throws Exception {
    JsonNode reached = test(office.partner());
    office.mailbox().refuseWith = 503;
    JsonNode away = test(office.partner());

    assertThat(reached.path("reached").asBoolean()).isTrue();
    assertThat(away.path("reached").asBoolean()).isFalse();
    assertThat(away.path("trouble").asString()).isEqualTo("the partner answered with 503");
  }

  @Test
  void aChangeKeepsTheKeyAndNeedsTheVersion() throws Exception {
    Map<String, Object> change = wanted("Another name", Desk.address("other"));
    change.remove("secret");
    change.put("status", "ACTIVE");
    String path = "/partners/" + office.partner();
    String tag = send("GET", path, null, "").headers().firstValue("ETag").orElseThrow();

    HttpResponse<String> changed = send("PUT", path, change, tag);
    HttpResponse<String> stale = send("PUT", path, change, tag);

    assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
    assertThat(stale.statusCode()).isEqualTo(412);
    assertThat(test(office.partner()).path("reached").asBoolean()).isTrue();
  }

  @Test
  void payersMustExistAndNamesAreUsedOnce() throws Exception {
    Map<String, Object> unknown = wanted("One", Desk.address("other"));
    unknown.put("payerIds", List.of(UUID.randomUUID()));

    assertThat(send("POST", "/partners", unknown, "").body()).contains("#/payerIds");
    assertThat(add(Desk.address("other")).statusCode()).isEqualTo(201);
    assertThat(add(Desk.address("other")).body()).contains("#/name");
  }

  private HttpResponse<String> add(String address) throws IOException, InterruptedException {
    return send("POST", "/partners", wanted("Clearing", address), "");
  }

  private static Map<String, Object> wanted(String name, String address) {
    return new HashMap<>(
        Map.of(
            "name",
            name,
            "payerIds",
            List.of(),
            "senderId",
            "CLAIMBUOY",
            "receiverId",
            "PAYERSIM",
            "address",
            address,
            "pollSeconds",
            60,
            "secret",
            StubPartner.SECRET));
  }

  private String audited() {
    return desk.read(
        office,
        () ->
            database
                .sql("select string_agg(detail::text, ' ') from audit_log")
                .query(String.class)
                .single());
  }

  private JsonNode test(UUID id) throws IOException, InterruptedException {
    return JsonMapper.shared().readTree(send("POST", "/partners/" + id + "/test", null, "").body());
  }

  private static UUID id(HttpResponse<String> answer) {
    return UUID.fromString(JsonMapper.shared().readTree(answer.body()).path("id").asString());
  }

  private HttpResponse<String> send(String method, String path, Object body, String tag)
      throws IOException, InterruptedException {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/edi/v1" + path))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .method(
                method,
                body == null
                    ? BodyPublishers.noBody()
                    : BodyPublishers.ofString(JsonMapper.shared().writeValueAsString(body)));
    if (!tag.isEmpty()) {
      request.header("If-Match", tag);
    }
    return HTTP.send(request.build(), BodyHandlers.ofString());
  }
}
