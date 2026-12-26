package io.claimbuoy.edi;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import io.claimbuoy.edi.BatchLine.Killed;
import io.claimbuoy.edi.BatchLine.Step;
import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.Outbound;
import io.claimbuoy.testkit.EventContract;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import({Desk.class, MovedClock.class, BatchLine.class})
class SendBatchIT {

  private static final Duration LEASE_IS_OVER = Duration.ofSeconds(121);
  private static final Duration LONG_AGO = Duration.ofMinutes(31);
  private static final String FIRST = "000000001";

  @Autowired private Desk desk;
  @Autowired private BatchLine line;
  @Autowired private MovedClock clock;
  @Autowired private JdbcClient database;

  private final UUID payer = UUID.randomUUID();
  private final UUID practice = UUID.randomUUID();
  private final SentClaims batch = SentClaims.of(practice, 2);
  private Office office;

  @BeforeEach
  void openAnOffice() {
    office = desk.openFor(payer);
  }

  @Test
  void aBatchLeavesAsOneFileAndIsToldOnce() {
    line.queue(office, payer, batch);
    line.until(office, batch, "SENT");
    line.send(office, payer, batch);

    String sent = new String(office.mailbox().stored.get(FIRST), US_ASCII);
    assertThat(sent.split("CLM\\*", -1)).hasSize(3);
    assertThat(sent.substring(102, 103)).isEqualTo("T");
    assertThat(line.row(office, batch))
        .containsEntry("claim_count", 2)
        .containsEntry("last_answer", "RECEIVED")
        .containsEntry("lease_token", null);
    assertThat(told()).containsExactly("BatchSent");
    assertThat(desk.states(office)).containsExactly("SENT");
    assertThat(theSetThatWeKnow()).isEqualTo(sent.split("ST\\*837\\*")[1].substring(0, 9));
    assertThat(line.told(office)).allSatisfy(SendBatchIT::isAsAgreedAndNamesNobody);
  }

  @ParameterizedTest
  @EnumSource(Step.class)
  void crashAtEachStep(Step step) {
    assertThatThrownBy(() -> line.send(line.workerThatDies(step), office, payer, batch))
        .isInstanceOf(Killed.class);
    assertThatThrownBy(() -> line.send(office, payer, batch))
        .isInstanceOf(IllegalStateException.class);
    clock.forward(LEASE_IS_OVER);

    line.send(office, payer, batch);

    assertThat(line.state(office, batch)).isEqualTo("SENT");
    assertThat(office.mailbox().stored).containsOnlyKeys(FIRST);
    assertThat(office.mailbox().puts()).isEqualTo(1);
    assertThat(told()).containsExactly("BatchSent");
    assertThat(desk.files(office)).hasSize(1);
  }

  @Test
  void twoWorkersSameBatch() throws InterruptedException {
    CountDownLatch inside = new CountDownLatch(1);
    CountDownLatch goOn = new CountDownLatch(1);
    Outbound slow =
        line.workerThat(
            Step.MARKED,
            () -> {
              inside.countDown();
              await(goOn);
            });

    List<CompletableFuture<Void>> both =
        IntStream.range(0, 2)
            .mapToObj(
                worker ->
                    CompletableFuture.runAsync(
                        () -> line.send(slow, office, payer, batch),
                        task -> Thread.ofVirtual().start(task)))
            .toList();
    assertThat(inside.await(20, TimeUnit.SECONDS)).isTrue();
    assertThatThrownBy(() -> CompletableFuture.anyOf(both.toArray(CompletableFuture[]::new)).join())
        .isInstanceOf(CompletionException.class)
        .hasCauseInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> line.send(office, payer, batch))
        .isInstanceOf(IllegalStateException.class);
    assertThat(office.mailbox().puts()).isZero();
    goOn.countDown();
    line.until(office, batch, "SENT");
    line.send(office, payer, batch);

    assertThat(office.mailbox().puts()).isEqualTo(1);
    assertThat(told()).containsExactly("BatchSent");
  }

  @Test
  void pausedWorkerCannotGoOn() throws InterruptedException {
    CountDownLatch goOn = new CountDownLatch(1);
    CompletableFuture<Void> paused = pausedAt(Step.MARKED, goOn);
    clock.forward(LEASE_IS_OVER);
    line.send(office, payer, batch);
    var ended = line.row(office, batch);

    goOn.countDown();
    paused.join();

    assertThat(ended).containsEntry("state", "SENT");
    assertThat(line.row(office, batch)).isEqualTo(ended);
    assertThat(office.mailbox().stored).containsOnlyKeys(FIRST);
    assertThat(office.mailbox().bodies).hasSize(2).containsOnly(office.mailbox().bodies.getFirst());
    assertThat(told()).containsExactly("BatchSent");
  }

  @Test
  void partnerStoresAfterTimeout() {
    office.mailbox().delayTheNextPut(false);
    CountDownLatch held = office.mailbox().heldPut;
    line.send(office, payer, batch);
    assertThat(line.state(office, batch)).isEqualTo("UNKNOWN");
    clock.forward(Duration.ofMinutes(5));

    line.watch(office);
    line.until(office, batch, "SENT");
    held.countDown();

    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> office.mailbox().receipts.size() == 2);
    assertThat(office.mailbox().receipts.getFirst()).isEqualTo(office.mailbox().receipts.getLast());
    assertThat(office.mailbox().stored).containsOnlyKeys(FIRST);
    assertThat(told()).containsExactly("BatchHeld", "BatchSent");
  }

  @Test
  void aPartnerThatStoredBeforeOurTimeoutIsNotSentTheFileAgain() {
    office.mailbox().delayTheNextPut(true);
    CountDownLatch held = office.mailbox().heldPut;
    line.send(office, payer, batch);
    assertThat(line.state(office, batch)).isEqualTo("UNKNOWN");

    line.send(office, payer, batch);
    held.countDown();

    assertThat(line.state(office, batch)).isEqualTo("SENT");
    assertThat(office.mailbox().puts()).isEqualTo(1);
  }

  @Test
  void partnerNeverStores() {
    office.mailbox().forgets = true;
    Outbound dying = line.workerThatDies(Step.PUT);
    for (int put = 0; put < 4; put++) {
      assertThatThrownBy(() -> line.send(dying, office, payer, batch)).isInstanceOf(Killed.class);
      clock.forward(LEASE_IS_OVER);
    }

    line.send(dying, office, payer, batch);

    assertThat(line.row(office, batch))
        .containsEntry("state", "HELD")
        .containsEntry("code", "NOT_RECEIVED");
    assertThat(office.mailbox().puts()).isEqualTo(4);
    line.watch(office);
    assertThat(line.state(office, batch)).isEqualTo("HELD");

    clock.forward(Duration.ofMinutes(11));
    HttpResponse<String> marked = line.press(office.tenant(), batch, "mark-not-sent");

    assertThat(marked.statusCode()).as(marked.body()).isEqualTo(200);
    assertThat(JsonPath.<String>read(marked.body(), "$.state")).isEqualTo("ABANDONED");
    assertThat(told()).containsExactly("BatchHeld", "BatchAbandoned");
    office.mailbox().forgets = false;
    theNextBatchTakesAnotherNumber();
  }

  @Test
  void partnerRefuses() {
    office.mailbox().refuseWith = 401;
    line.send(office, payer, batch);
    line.send(office, payer, batch);

    assertThat(line.row(office, batch))
        .containsEntry("state", "REFUSED")
        .containsEntry("code", "HTTP_401");
    assertThat(office.mailbox().puts()).isEqualTo(1);

    office.mailbox().refuseWith = 0;
    assertThat(line.press(office.tenant(), batch, "send-again").statusCode()).isEqualTo(200);
    line.until(office, batch, "SENT");
    assertThat(line.press(office.tenant(), batch, "send-again").statusCode()).isEqualTo(409);
    assertThat(office.mailbox().puts()).isEqualTo(2);
    assertThat(told()).containsExactly("BatchHeld", "BatchSent");
  }

  @Test
  void aReusedNumberIsNotSentAgainButMayBeGivenUp() {
    office.mailbox().stored.put(FIRST, new byte[] {1});
    line.send(office, payer, batch);

    assertThat(line.row(office, batch))
        .containsEntry("state", "REFUSED")
        .containsEntry("code", "CONTROL_NUMBER_REUSED");
    refuses("send-again", "number-reused");

    clock.forward(Duration.ofMinutes(11));
    assertThat(line.press(office.tenant(), batch, "mark-not-sent").statusCode()).isEqualTo(200);
    assertThat(told()).containsExactly("BatchHeld", "BatchAbandoned");
    theNextBatchTakesAnotherNumber();
  }

  @Test
  void markNotSentNeedsPartnerAnswer() {
    office.mailbox().refuseWith = 503;
    line.send(office, payer, batch);
    assertThat(line.state(office, batch)).isEqualTo("UNKNOWN");

    office.mailbox().refuseWith = 0;
    clock.forward(Duration.ofMinutes(9));
    refuses("mark-not-sent", "partner-answer-needed");

    office.mailbox().refuseWith = 503;
    clock.forward(Duration.ofMinutes(2));
    refuses("mark-not-sent", "partner-answer-needed");
    office.mailbox().refuseWith = 401;
    refuses("mark-not-sent", "partner-answer-needed");
    assertThat(line.state(office, batch)).isEqualTo("UNKNOWN");
    assertThat(told()).containsExactly("BatchHeld");
  }

  @Test
  void aFileThatArrivedCannotBeGivenUp() {
    assertThatThrownBy(() -> line.send(line.workerThatDies(Step.PUT), office, payer, batch))
        .isInstanceOf(Killed.class);
    office.mailbox().refuseWith = 503;
    clock.forward(LONG_AGO);
    line.send(office, payer, batch);
    office.mailbox().refuseWith = 0;

    refuses("mark-not-sent", "partner-answer-needed");
    line.send(office, payer, batch);

    assertThat(line.state(office, batch)).isEqualTo("SENT");
  }

  @Test
  void aBatchThatDiedBeforeItsFileIsGivenUpAtOnce() {
    assertThatThrownBy(() -> line.send(line.workerThatDies(Step.FILLED), office, payer, batch))
        .isInstanceOf(Killed.class);
    clock.forward(LONG_AGO);
    line.watch(office);

    assertThat(line.row(office, batch))
        .containsEntry("state", "HELD")
        .containsEntry("code", "STUCK");
    assertThat(line.press(office.tenant(), batch, "mark-not-sent").statusCode()).isEqualTo(200);
    assertThat(office.mailbox().calls).isEmpty();
    assertThat(told()).containsExactly("BatchHeld", "BatchAbandoned");
  }

  @Test
  void abandonBeatsPausedWorker() throws InterruptedException {
    CountDownLatch goOn = new CountDownLatch(1);
    CompletableFuture<Void> paused = pausedAt(Step.PREPARED, goOn);
    clock.forward(LONG_AGO);
    line.watch(office);
    assertThat(line.press(office.tenant(), batch, "mark-not-sent").statusCode()).isEqualTo(200);

    goOn.countDown();
    paused.join();

    assertThat(line.state(office, batch)).isEqualTo("ABANDONED");
    assertThat(office.mailbox().puts()).isZero();
  }

  @Test
  void otherHashIsNotOurs() {
    assertThatThrownBy(() -> line.send(line.workerThatDies(Step.MARKED), office, payer, batch))
        .isInstanceOf(Killed.class);
    office.mailbox().stored.put(FIRST, new byte[] {1});
    clock.forward(LEASE_IS_OVER);

    line.send(office, payer, batch);

    assertThat(line.row(office, batch))
        .containsEntry("state", "REFUSED")
        .containsEntry("code", "CONTROL_NUMBER_REUSED");
    assertThat(told()).containsExactly("BatchHeld");
  }

  @Test
  void deadMessageInSending() {
    assertThatThrownBy(() -> line.send(line.workerThatDies(Step.MARKED), office, payer, batch))
        .isInstanceOf(Killed.class);
    clock.forward(LONG_AGO);

    line.watch(office);
    line.until(office, batch, "SENT");

    assertThat(told()).containsExactly("BatchHeld", "BatchSent");
    assertThat(office.mailbox().calls).first().asString().startsWith("GET in/status");
    assertThat(office.mailbox().puts()).isEqualTo(1);
  }

  @Test
  void unknownBlocksResubmission() {
    office.mailbox().refuseWith = 503;
    line.send(office, payer, batch);
    office.mailbox().refuseWith = 0;
    SentClaims again =
        SentClaims.inBatch(
            practice, batch.submissions(), List.of(SentClaims.STREET, SentClaims.STREET));

    refuses("send-again", "batch-moved");
    line.send(office, payer, again);

    assertThat(line.state(office, again)).isEqualTo("ABANDONED");
    assertThat(office.mailbox().puts()).isEqualTo(1);
    assertThat(office.mailbox().stored).isEmpty();
  }

  @Test
  void badClaimLeavesOthers() {
    SentClaims mixed =
        SentClaims.of(practice, List.of(SentClaims.STREET, "1 Odd~Way", SentClaims.STREET));

    line.send(office, payer, mixed);

    assertThat(line.row(office, mixed))
        .containsEntry("state", "SENT")
        .containsEntry("claim_count", 2);
    assertThat(new String(office.mailbox().stored.get(FIRST), US_ASCII).split("CLM\\*", -1))
        .hasSize(3);
    assertThat(told()).containsExactly("BatchClaimsOmitted", "BatchSent");
    String omitted = line.told(office).getFirst();
    assertThat(JsonPath.<List<String>>read(omitted, "$.payload.claims[*].submissionId"))
        .containsExactly(mixed.submissions().get(1).toString());
    assertThat(JsonPath.<List<String>>read(omitted, "$.payload.claims[*].field"))
        .containsExactly("subscriber.address.line1");
    assertThat(desk.count(office, "outbound_claim")).isEqualTo(2);
    assertThat(line.told(office)).allSatisfy(SendBatchIT::isAsAgreedAndNamesNobody);
  }

  @Test
  void aBatchOfBadClaimsMakesNoFile() {
    SentClaims bad = SentClaims.of(practice, List.of("1 Odd~Way"));

    line.send(office, payer, bad);

    assertThat(line.state(office, bad)).isEqualTo("ABANDONED");
    assertThat(told()).containsExactly("BatchClaimsOmitted");
    assertThat(desk.count(office, "raw_file")).isZero();
    assertThat(office.mailbox().calls).isEmpty();
  }

  @Test
  void aLargeBatchIsFetchedInParts() {
    SentClaims large = SentClaims.of(practice, 1);
    UUID after = large.submissions().getFirst();
    UUID second = UUID.randomUUID();
    large.publish(null, List.of(SentClaims.claim(after, SentClaims.STREET)), after);
    large.publish(after, List.of(SentClaims.claim(second, SentClaims.STREET)), null);

    line.send(office, payer, large);

    assertThat(line.row(office, large))
        .containsEntry("state", "SENT")
        .containsEntry("claim_count", 2);
    assertThat(positions()).containsExactly(1, 2);
  }

  @Test
  void aPayerWithoutAPartnerWaitsForAPerson() {
    line.send(office, UUID.randomUUID(), batch);

    assertThat(line.row(office, batch))
        .containsEntry("state", "HELD")
        .containsEntry("code", "NO_PARTNER");
    assertThat(told()).containsExactly("BatchHeld");
  }

  @Test
  void aFileThatArrivesAfterItWasGivenUpIsTold() {
    office.mailbox().delayTheNextPut(false);
    CountDownLatch held = office.mailbox().heldPut;
    line.send(office, payer, batch);
    clock.forward(Duration.ofMinutes(11));
    assertThat(line.press(office.tenant(), batch, "mark-not-sent").statusCode()).isEqualTo(200);
    held.countDown();
    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> !office.mailbox().stored.isEmpty());

    clock.forward(Duration.ofDays(1));
    line.watch(office);
    Awaitility.await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () ->
                assertThat(told())
                    .containsExactly("BatchHeld", "BatchAbandoned", "BatchArrivedLate"));
    clock.forward(Duration.ofDays(1));
    line.watch(office);
    line.send(office, payer, batch);

    assertThat(told()).hasSize(3);
    assertThat(line.told(office)).allSatisfy(SendBatchIT::isAsAgreedAndNamesNobody);
  }

  @Test
  void aGivenUpBatchIsAskedForThreeDays() {
    office.mailbox().refuseWith = 503;
    line.send(office, payer, batch);
    office.mailbox().refuseWith = 0;
    clock.forward(Duration.ofMinutes(11));
    line.press(office.tenant(), batch, "mark-not-sent");

    for (int day = 1; day <= 5; day++) {
      clock.forward(Duration.ofDays(1).plusMinutes(1));
      line.watch(office);
      boolean isWatched = day < 3;
      assertThat(line.row(office, batch).get("next_question_at") != null).isEqualTo(isWatched);
    }
    assertThat(told()).containsExactly("BatchHeld", "BatchAbandoned");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/send-again", "/mark-not-sent"})
  void aBatchIsHiddenFromOthers(String path) {
    line.send(office, payer, batch);
    String method = path.isEmpty() ? "GET" : "POST";

    assertThat(
            line.call(desk.open().tenant(), method, "/" + batch.batch() + path, true).statusCode())
        .isEqualTo(404);
    assertThat(line.call(office.tenant(), method, "/" + batch.batch() + path, false).statusCode())
        .isEqualTo(404);
  }

  @Test
  void theListIsFilteredByState() {
    line.send(office, payer, batch);
    SentClaims bad = SentClaims.of(practice, List.of("1 Odd~Way"));
    line.send(office, payer, bad);

    HttpResponse<String> sent = line.call(office.tenant(), "GET", "?state=SENT", true);

    assertThat(sent.statusCode()).as(sent.body()).isEqualTo(200);
    assertThat(JsonPath.<Collection<String>>read(sent.body(), "$.items[*].id"))
        .containsExactly(batch.batch().toString());
    assertThat(line.call(office.tenant(), "GET", "", true).body())
        .contains(batch.batch().toString(), bad.batch().toString());
  }

  private void theNextBatchTakesAnotherNumber() {
    SentClaims next = SentClaims.of(practice, 2);
    line.send(office, payer, next);
    assertThat(line.state(office, next)).isEqualTo("SENT");
    assertThat(office.mailbox().stored).containsKey("000000002");
  }

  private void refuses(String button, String type) {
    HttpResponse<String> answer = line.press(office.tenant(), batch, button);
    assertThat(answer.statusCode()).as(answer.body()).isEqualTo(409);
    assertThat(answer.body()).contains(type);
  }

  private CompletableFuture<Void> pausedAt(Step step, CountDownLatch goOn)
      throws InterruptedException {
    CountDownLatch inside = new CountDownLatch(1);
    Outbound slow =
        line.workerThat(
            step,
            () -> {
              inside.countDown();
              await(goOn);
            });
    CompletableFuture<Void> paused =
        CompletableFuture.runAsync(
            () -> line.send(slow, office, payer, batch), task -> Thread.ofVirtual().start(task));
    assertThat(inside.await(20, TimeUnit.SECONDS)).isTrue();
    return paused;
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await(60, TimeUnit.SECONDS);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }

  private List<String> told() {
    return line.told(office).stream()
        .map(event -> JsonPath.<String>read(event, "$.eventType"))
        .toList();
  }

  private String theSetThatWeKnow() {
    return desk.read(
        office,
        () -> database.sql("select set_control from transaction_set").query(String.class).single());
  }

  private List<Integer> positions() {
    return desk.read(
        office,
        () ->
            database
                .sql("select position from outbound_claim order by position")
                .query(Integer.class)
                .list());
  }

  private static void isAsAgreedAndNamesNobody(String event) {
    assertThat(EventContract.faults("cb.edi.answer.v1", event)).isEmpty();
    assertThat(event).doesNotContain(InquiryLine.MEMBER, "Testerson", "Odd");
  }
}
