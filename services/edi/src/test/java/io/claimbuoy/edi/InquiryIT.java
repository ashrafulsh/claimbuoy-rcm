package io.claimbuoy.edi;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.FileStore;
import io.claimbuoy.edi.application.Inquiries;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.SignedTokens;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;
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
class InquiryIT {

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String MEMBER = "ZZM0000001";

  @LocalServerPort private int port;
  @Autowired private Desk desk;
  @Autowired private JdbcClient database;
  @Autowired private Inquiries inquiries;
  @Autowired private FileStore files;

  private final UUID payer = UUID.randomUUID();
  private final UUID check = UUID.randomUUID();
  private final String trace = traceOf(check);
  private Office office;

  @BeforeEach
  void openAnOffice() {
    office = desk.openFor(payer);
  }

  @Test
  void anAnswerInTimeIsReturnedStoredAndToldOnce() {
    HttpResponse<String> answer = ask(wish(check));
    HttpResponse<String> again = ask(wish(check));

    assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
    assertThat(JsonPath.<String>read(answer.body(), "$.state")).isEqualTo("ACTIVE");
    assertThat(JsonPath.<Boolean>read(answer.body(), "$.texts")).isTrue();
    assertThat(again.body()).isEqualTo(answer.body());
    assertThat(office.mailbox().calls).containsExactly("POST realtime");
    assertThat(desk.states(office)).containsExactlyInAnyOrder("SENT", "PROCESSED");
    assertThat(events()).hasSize(1).allSatisfy(InquiryIT::isAsAgreedAndNamesNobody);
    assertThat(filesByTheirIds()).containsExactly("OUT", "IN");
  }

  private List<String> filesByTheirIds() {
    return desk.read(
        office,
        () ->
            database
                .sql(
                    "select direction from raw_file where uuid_extract_version(id) = 7 order by id")
                .query(String.class)
                .list());
  }

  @Test
  void theQuestionIsKeptAndNotSentThroughTheMailbox() {
    ask(wish(check));
    office.mailbox().calls.clear();
    desk.read(
        office,
        () ->
            database
                .sql("update raw_file set state = 'PREPARED' where direction = 'OUT'")
                .update());

    desk.poll(office);

    assertThat(office.mailbox().calls).containsExactly("GET out");
    String text =
        desk.read(
            office,
            () ->
                new String(
                    files
                        .chunk(
                            database
                                .sql("select request_file_id from inquiry")
                                .query(UUID.class)
                                .single(),
                            0)
                        .orElseThrow(),
                    US_ASCII));
    assertThat(text).contains("ST*270*", "TRN*1*" + trace, MEMBER, "EQ*ZA~");
  }

  @Test
  void aSlowPayerIsAskedAgainFromTheQueueAndCountsOnce() {
    office.mailbox().heldReply = new CountDownLatch(1);
    Instant begun = Instant.now();
    HttpResponse<String> silent = ask(wish(check));
    Duration waited = Duration.between(begun, Instant.now());
    office.mailbox().heldReply.countDown();

    askAgain(check);
    askAgain(check);

    assertThat(silent.statusCode()).isEqualTo(503);
    assertThat(waited).isBetween(Duration.ofMillis(900), Duration.ofSeconds(3));
    assertThat(events()).hasSize(1).allSatisfy(event -> assertThat(event).contains("ACTIVE"));
    assertThat(office.mailbox().calls).containsExactly("POST realtime", "POST realtime");
  }

  @Test
  void afterTheLastTryTheCheckHasFailedAndALaterAnswerStillCounts() {
    office.mailbox().refuseWith = 504;
    ask(wish(check));
    for (int number = 1; number <= 5; number++) {
      assertThatThrownBy(() -> askAgain(check)).isInstanceOf(PartnerAway.class);
      assertThat(events()).hasSize(number < 4 ? 0 : 1);
    }
    office.mailbox().refuseWith = 0;
    askAgain(check);

    assertThat(events()).hasSize(2);
    assertThat(events().getFirst()).contains("FAILED", "NO_ANSWER");
    assertThat(events().getLast()).contains("ACTIVE");
    assertThat(events()).allSatisfy(InquiryIT::isAsAgreedAndNamesNobody);
  }

  @Test
  void aPayerWithoutAPartnerCannotBeAsked() {
    Map<String, Object> wish = wish(check);
    wish.put("payerId", UUID.randomUUID());

    HttpResponse<String> answer = ask(wish);

    assertThat(answer.statusCode()).isEqualTo(200);
    assertThat(JsonPath.<String>read(answer.body(), "$.trouble")).isEqualTo("NO_PARTNER");
    assertThat(events()).hasSize(1).allSatisfy(InquiryIT::isAsAgreedAndNamesNobody);
  }

  @Test
  void aNameThatCannotBeWrittenUsesNoNumber() {
    Map<String, Object> wish = wish(check);
    wish.put("payerName", "Zorb~latt");

    assertThat(JsonPath.<String>read(ask(wish).body(), "$.trouble")).isEqualTo("NOT_WRITABLE");
    assertThat(desk.count(office, "raw_file") + desk.count(office, "inquiry")).isZero();
    assertThat(desk.count(office, "control_counter")).isZero();
  }

  @Test
  void aQuestionThatNeverArrivedIsReadFromBilling() {
    SignedTokens.LOCAL.question(check, wish(check));

    askAgain(check);

    assertThat(events()).hasSize(1).allSatisfy(event -> assertThat(event).contains("ACTIVE"));
  }

  @Test
  void theSameCheckTwiceAtOnceIsToldOnce() {
    List<HttpResponse<String>> answers =
        IntStream.range(0, 4)
            .mapToObj(number -> CompletableFuture.supplyAsync(() -> ask(wish(check))))
            .toList()
            .stream()
            .map(CompletableFuture::join)
            .toList();

    assertThat(answers).allSatisfy(answer -> assertThat(answer.statusCode()).isEqualTo(200));
    assertThat(office.mailbox().calls).containsExactly("POST realtime");
    assertThat(events()).hasSize(1);
    assertThat(desk.count(office, "inquiry")).isEqualTo(1);
  }

  @Test
  void aCrowdOfQuestionsReachesThePartnerTwentyAtATime() {
    office.mailbox().heldReply = new CountDownLatch(1);
    List<CompletableFuture<Integer>> asked =
        IntStream.range(0, 30)
            .mapToObj(
                number ->
                    CompletableFuture.supplyAsync(
                        () -> ask(wish(UUID.randomUUID())).statusCode(),
                        task -> Thread.ofVirtual().start(task)))
            .toList();
    List<Integer> answers = asked.stream().map(CompletableFuture::join).toList();
    office.mailbox().heldReply.countDown();

    assertThat(office.mailbox().calls).hasSizeLessThanOrEqualTo(20);
    assertThat(answers).containsOnly(503);
  }

  @Test
  void aPartnerThatFailsAgainAndAgainIsLeftAlone() {
    office.mailbox().refuseWith = 503;
    for (int number = 0; number < 12; number++) {
      UUID other = UUID.randomUUID();
      assertThat(ask(wish(other)).statusCode()).isEqualTo(503);
    }

    assertThat(office.mailbox().calls).hasSize(10);
  }

  @Test
  void theWordsOfThePayerAreForBillingOfTheSameCompanyOnly() {
    assertThat(words(office.tenant()).statusCode()).isEqualTo(404);
    ask(wish(check));

    assertThat(JsonPath.<List<String>>read(words(office.tenant()).body(), "$.texts"))
        .containsExactly("ZZ CALL WOBBLE");
    assertThat(words(desk.open().tenant()).statusCode()).isEqualTo(404);
  }

  @Test
  void anotherCheckCannotUseTheNumber() {
    ask(wish(check));
    Map<String, Object> other = wish(UUID.randomUUID());
    other.put("trace", trace);

    assertThat(ask(other).statusCode()).isEqualTo(404);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "payerName",
        "payerCode",
        "providerName",
        "npi",
        "memberId",
        "subscriber",
        "serviceType",
        "onDate"
      })
  void everyPartOfAQuestionIsNeeded(String part) {
    Map<String, Object> wish = wish(UUID.randomUUID());
    wish.put(part, null);

    HttpResponse<String> answer = ask(wish);

    assertThat(answer.statusCode()).as(answer.body()).isEqualTo(422);
    assertThat(answer.body()).contains("#/" + part);
  }

  private void askAgain(UUID id) {
    Desk.inside(
        office.tenant(),
        () -> {
          inquiries.askAgain(id, traceOf(id));
          return null;
        });
  }

  private static void isAsAgreedAndNamesNobody(String event) {
    assertThat(EventContract.faults("cb.edi.answer.v1", event)).isEmpty();
    assertThat(event).doesNotContain(MEMBER, "TESTERSON", "Testerson", "WOBBLE");
  }

  private List<String> events() {
    return desk.read(
        office,
        () ->
            database
                .sql(
                    "select payload::text from outbox where destination = 'cb.edi.answer.v1' order by seq")
                .query(String.class)
                .list());
  }

  private static String traceOf(UUID id) {
    return "CB" + id.toString().replace("-", "").substring(0, 18).toUpperCase(Locale.ROOT);
  }

  private Map<String, Object> wish(UUID id) {
    Map<String, Object> wish = new HashMap<>();
    wish.put("checkId", id);
    wish.put("practiceId", UUID.randomUUID());
    wish.put("trace", traceOf(id));
    wish.put("payerId", payer);
    wish.put("payerName", "Zorblatt Mutual (DEMO)");
    wish.put("payerCode", "ZZPAY01");
    wish.put("providerName", "Quillfeather Family Practice");
    wish.put("npi", "9000000015");
    wish.put("memberId", MEMBER);
    wish.put(
        "subscriber",
        Map.of(
            "firstName", "Wobble", "lastName", "Testerson", "birthDate", "1980-02-29", "sex", "U"));
    wish.put("serviceType", "ZA");
    wish.put("onDate", "2026-12-26");
    return wish;
  }

  private HttpResponse<String> ask(Map<String, Object> wish) {
    return send(
        office.tenant(),
        request("/internal/v1/eligibility")
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(JsonMapper.shared().writeValueAsString(wish))));
  }

  private HttpResponse<String> words(UUID tenant) {
    return send(tenant, request("/internal/v1/eligibility/" + check + "/words").GET());
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
  }

  private static HttpResponse<String> send(UUID tenant, HttpRequest.Builder request) {
    try {
      return HTTP.send(
          request
              .header("Authorization", "Bearer " + SignedTokens.LOCAL.service("billing"))
              .header("X-CB-Tenant", tenant.toString())
              .build(),
          BodyHandlers.ofString());
    } catch (IOException broken) {
      throw new IllegalStateException(broken);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }
}
