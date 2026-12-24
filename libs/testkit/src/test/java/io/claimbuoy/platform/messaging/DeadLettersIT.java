package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.FACTS;
import static io.claimbuoy.platform.messaging.ProbeApplication.WORK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.rabbitmq.client.Channel;
import io.claimbuoy.testkit.LocalService;
import io.claimbuoy.testkit.RoundTrips;
import io.claimbuoy.testkit.SignedTokens;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.RecordsToDelete;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.RabbitUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.web.servlet.client.RestTestClient;

class DeadLettersIT extends MessagingTest {

  private static final String ALL = "/api/ledger/v1/platform/dead-letters";
  private static final int NEVER_WORKS = 1000;
  private static final int ONCE_MORE = 5;
  private static final String REASON = "The partner sent this file twice.";

  record Letter(
      String id,
      String kind,
      String source,
      String reader,
      String type,
      UUID messageId,
      UUID tenantId,
      String at,
      int attempts,
      String error,
      String state) {}

  record Letters(List<Letter> items, String next) {}

  @Autowired private RestTestClient client;
  @Autowired private RoundTrips trips;
  @Autowired private Clock clock;
  @Autowired private KafkaAdmin topics;
  @Autowired private ConnectionFactory rabbit;

  @Test
  void showsWhereAMessageFailedButNeverItsContent() {
    UUID entity = UUID.randomUUID();
    UUID event = parkedEvent(entity, NEVER_WORKS);

    String answer = text(ALL + "?limit=100");

    assertThat(answer).contains(event.toString()).doesNotContain(entity.toString());
    Letter letter = find(event);
    assertThat(letter.kind()).isEqualTo("EVENT");
    assertThat(letter.source()).isEqualTo(FACTS);
    assertThat(letter.reader()).isEqualTo("ledger.facts");
    assertThat(letter.type()).isEqualTo(ProbeApplication.NOTED);
    assertThat(letter.tenantId()).isEqualTo(Effects.TENANT);
    assertThat(letter.attempts()).isGreaterThanOrEqualTo(4);
    assertThat(letter.error()).isEqualTo("IllegalStateException");
  }

  @Test
  void aReplayedEventLeavesTheList() {
    UUID entity = UUID.randomUUID();
    UUID event = parkedEvent(entity, ONCE_MORE);

    await()
        .atMost(PATIENCE)
        .until(
            () -> {
              post(find(event).id() + "/replay", Map.of());
              pause(Duration.ofMillis(500));
              return stateOf("facts", event).equals("REPLAYED");
            });

    awaitNumbers(entity, 1);
    assertThat(post("event:ledger.facts:" + event + "/replay", Map.of())).isEqualTo(404);
    assertThat(list("?state=REPLAYED&limit=100").items())
        .extracting(Letter::messageId)
        .contains(event);
  }

  @Test
  void aReplayFollowsTheTopicAndNotTheClock() {
    UUID entity = UUID.randomUUID();
    Event first = noted(entity, 1);
    Event second = noted(entity, 2);
    parkedAt(first, clock, kept(first));
    parkedAt(second, Clock.offset(clock, Duration.ofHours(-1)), kept(second));

    assertThat(post(address(first), Map.of())).isEqualTo(202);

    awaitNumbers(entity, 1, 2);
  }

  @Test
  void aReplayRefusesAnotherEventAtThePlace() {
    UUID entity = UUID.randomUUID();
    Event wanted = noted(entity, 1);
    parkedAt(wanted, clock, kept(noted(entity, 2)));

    assertThat(post(address(wanted), Map.of())).isEqualTo(202);

    await().atMost(PATIENCE).until(() -> find(wanted.eventId()).error().contains("another event"));
    assertThat(effects.numbers("facts", entity)).isEmpty();
  }

  @Test
  void aReplayOfALetterThatIsGoneSaysSoAndEnds() throws Exception {
    Event lost = noted(UUID.randomUUID(), 1);
    Inbox.Place place = kept(lost);
    parkedAt(lost, clock, place);
    try (Admin client = Admin.create(topics.getConfigurationProperties())) {
      client
          .deleteRecords(
              Map.of(
                  new TopicPartition(DeadTopics.name(FACTS), place.partition()),
                  RecordsToDelete.beforeOffset(place.offset() + 1)))
          .all()
          .get();
    }

    assertThat(post(address(lost), Map.of())).isEqualTo(202);

    await().atMost(PATIENCE).until(() -> find(lost.eventId()).error().contains("any more"));
    int attempts = find(lost.eventId()).attempts();
    pause(Duration.ofSeconds(1));
    assertThat(find(lost.eventId()).attempts()).isEqualTo(attempts);
  }

  @Test
  void aDeadJobThatSomebodyLooksAtIsStillFound() throws Exception {
    UUID job =
        enqueue(List.of(Effects.message(WORK, UUID.randomUUID(), 1, NEVER_WORKS))).getFirst();
    awaitLetter(job);

    try (ExecutorService person = Executors.newSingleThreadExecutor()) {
      Future<Integer> discarded;
      try (Channel other = rabbit.createConnection().createChannel(false)) {
        RabbitUtils.setPhysicalCloseRequired(other, true);
        while (other.basicGet(WORK + Catalogue.Queue.DEAD, false) != null) {
          assertThat(other.isOpen()).isTrue();
        }
        discarded =
            person.submit(
                () -> post("job:" + WORK + ":" + job + "/discard", Map.of("reason", REASON)));
        pause(Duration.ofMillis(300));
      }
      assertThat(discarded.get()).isEqualTo(204);
    }
  }

  private static String address(Event event) {
    return "event:ledger.facts:" + event.eventId() + "/replay";
  }

  private static Event noted(UUID entity, int number) {
    return new Event(
        UUID.randomUUID(),
        ProbeApplication.NOTED,
        1,
        Instant.now(),
        Effects.TENANT,
        null,
        null,
        null,
        Event.JSON.valueToTree(Map.of("entity", entity, "number", number, "failures", 0)));
  }

  private Inbox.Place kept(Event event) {
    RecordMetadata place =
        kafkaTemplate
            .send(DeadTopics.name(FACTS), keyOf(event), Event.JSON.writeValueAsString(event))
            .join()
            .getRecordMetadata();
    return new Inbox.Place(place.partition(), place.offset());
  }

  private static String keyOf(Event event) {
    return Effects.TENANT + ":" + event.payload().path("entity").asString();
  }

  private void parkedAt(Event event, Clock time, Inbox.Place place) {
    Inbox.Entry entry =
        new Inbox.Entry(event.eventId(), keyOf(event), FACTS, ProbeApplication.NOTED);
    effects.in(
        Effects.TENANT,
        () -> {
          new Inbox(database, time)
              .park("ledger.facts", List.of(entry), Map.of(event.eventId(), place), 1, "Probe");
          return null;
        });
  }

  @Test
  void aDiscardedEventNeedsAReasonAndGoesAlone() {
    UUID entity = UUID.randomUUID();
    List<UUID> events =
        publish(
            List.of(
                Effects.message(FACTS, entity, 1, NEVER_WORKS),
                Effects.message(FACTS, entity, 2, 0)));
    awaitState("facts", events.getLast(), "PARKED");
    String first = "event:ledger.facts:" + events.getFirst();

    assertThat(post(first + "/discard", Map.of("reason", "too short"))).isEqualTo(422);
    assertThat(post(first + "/discard", Map.of())).isEqualTo(422);
    assertThat(post(first + "/discard", Map.of("reason", "two\nlines of text"))).isEqualTo(422);
    assertThat(post(first + "/discard", Map.of("reason", REASON))).isEqualTo(204);

    assertThat(entriesOf(first)).containsExactly("DEAD_LETTER_DISCARDED: " + REASON);
    assertThat(stateOf("facts", events.getFirst())).isEqualTo("DISCARDED");
    assertThat(stateOf("facts", events.getLast())).isEqualTo("PARKED");
    post("event:ledger.facts:" + events.getLast() + "/replay", Map.of());
    awaitNumbers(entity, 2);
  }

  @Test
  void aDeadJobIsReplayedOrDiscarded() {
    UUID entity = UUID.randomUUID();
    UUID again = enqueue(List.of(Effects.message(WORK, entity, 1, ONCE_MORE + 1))).getFirst();
    UUID gone =
        enqueue(List.of(Effects.message(WORK, UUID.randomUUID(), 1, NEVER_WORKS))).getFirst();
    UUID untouched =
        enqueue(List.of(Effects.message(WORK, UUID.randomUUID(), 1, NEVER_WORKS))).getFirst();
    Letter letter = awaitLetter(again);
    awaitLetter(gone);
    awaitLetter(untouched);
    assertThat(letter.kind()).isEqualTo("JOB");
    assertThat(letter.at()).isNotNull();

    assertThat(post(letter.id() + "/replay", Map.of())).isEqualTo(202);
    assertThat(post("job:" + WORK + ":" + gone + "/discard", Map.of("reason", REASON)))
        .isEqualTo(204);

    assertThat(entriesOf(letter.id())).containsExactly("DEAD_LETTER_REPLAYED: ");
    assertThat(entriesOf("job:" + WORK + ":" + gone))
        .containsExactly("DEAD_LETTER_DISCARDED: " + REASON);
    await().atMost(PATIENCE).until(() -> effects.numbers(WORK, entity).equals(List.of(1)));
    assertThat(list("").items())
        .extracting(Letter::messageId)
        .contains(untouched)
        .doesNotContain(again, gone);
  }

  @Test
  void lookingAtDeadJobsHoldsNoneBack() throws Exception {
    UUID job =
        enqueue(List.of(Effects.message(WORK, UUID.randomUUID(), 1, NEVER_WORKS))).getFirst();
    awaitLetter(job);

    Callable<Letter> look = () -> maybe(job);
    try (ExecutorService people = Executors.newFixedThreadPool(4)) {
      assertThat(people.invokeAll(Collections.nCopies(40, look)).stream().map(Future::resultNow))
          .doesNotContainNull();
    }
  }

  @Test
  void twoPeoplePressingAtOnceDiscardOnlyOnce() throws Exception {
    UUID job =
        enqueue(List.of(Effects.message(WORK, UUID.randomUUID(), 1, NEVER_WORKS))).getFirst();
    awaitLetter(job);
    UUID event = parkedEvent(UUID.randomUUID(), NEVER_WORKS);
    UUID unsent = publish(List.of(tooLarge())).getFirst();
    awaitLetter(unsent);

    for (String id :
        List.of("job:" + WORK + ":" + job, "event:ledger.facts:" + event, "unsent:" + unsent)) {
      Callable<Integer> press = () -> post(id + "/discard", Map.of("reason", REASON));
      try (ExecutorService people = Executors.newFixedThreadPool(2)) {
        assertThat(people.invokeAll(List.of(press, press)).stream().map(Future::resultNow))
            .containsExactlyInAnyOrder(204, 404);
      }
      assertThat(entriesOf(id)).containsExactly("DEAD_LETTER_DISCARDED: " + REASON);
    }
  }

  @Test
  void aMessageThatNeverLeftIsShownToo() {
    UUID event = publish(List.of(tooLarge())).getFirst();
    Letter letter =
        await().atMost(Duration.ofSeconds(30)).until(() -> maybe(event), found -> found != null);

    assertThat(letter.kind()).isEqualTo("UNSENT");
    assertThat(letter.error()).isEqualTo("too large");
    assertThat(post(letter.id() + "/discard", Map.of("reason", REASON))).isEqualTo(204);
    assertThat(entriesOf(letter.id())).containsExactly("DEAD_LETTER_DISCARDED: " + REASON);
    assertThat(maybe(event)).isNull();
  }

  @Test
  void pagesFollowEachOther() {
    List<UUID> events =
        publish(
            Stream.generate(() -> Effects.message(FACTS, UUID.randomUUID(), 1, NEVER_WORKS))
                .limit(5)
                .toList());
    events.forEach(event -> awaitState("facts", event, "PARKED"));

    List<UUID> seen = new ArrayList<>();
    String cursor = "";
    while (cursor != null) {
      Letters page = list("?limit=2" + cursor);
      page.items().stream()
          .filter(letter -> letter.kind().equals("EVENT"))
          .forEach(letter -> seen.add(letter.messageId()));
      cursor = page.next() == null ? null : "&cursor=" + page.next();
    }

    assertThat(seen).containsAll(events).doesNotHaveDuplicates();
  }

  @Test
  void oneAndFiftyEntriesNeedTheSameRoundTrips() {
    Stream.generate(() -> noted(UUID.randomUUID(), 1))
        .limit(50)
        .forEach(event -> parkedAt(event, clock, new Inbox.Place(0, 0)));
    assertThat(list("?limit=100").items()).hasSizeGreaterThanOrEqualTo(50);

    int one = trips.during(() -> list("?limit=1"));
    int fifty = trips.during(() -> list("?limit=50"));

    assertThat(fifty).isEqualTo(one).isLessThanOrEqualTo(2);
  }

  @Test
  void wrongAddressesAreRefused() {
    assertThat(status("?state=DONE")).isEqualTo(400);
    assertThat(status("?cursor=nonsense")).isEqualTo(400);
    for (String id :
        List.of(
            "event:ledger.facts:nonsense",
            "event:ledger.facts:" + UUID.randomUUID(),
            "job:cb.edi.send-batch:" + UUID.randomUUID(),
            "unsent:" + UUID.randomUUID(),
            "something")) {
      assertThat(post(id + "/replay", Map.of())).as(id).isEqualTo(404);
    }
  }

  @Test
  void aPersonOfATenantSeesNothing() {
    String person = SignedTokens.LOCAL.person(Effects.TENANT, UUID.randomUUID(), "TENANT_ADMIN");

    client
        .get()
        .uri(ALL)
        .header("Authorization", "Bearer " + person)
        .exchange()
        .expectStatus()
        .isForbidden();
  }

  @Test
  void theBrokerAwayIsSaidPlainly() {
    LocalService.RABBIT.pause();

    assertThat(text(ALL)).contains("broker-unavailable");
  }

  @Test
  void nothingIsDiscardedWithoutItsEntry() {
    UUID job =
        enqueue(List.of(Effects.message(WORK, UUID.randomUUID(), 1, NEVER_WORKS))).getFirst();
    awaitLetter(job);
    UUID event = parkedEvent(UUID.randomUUID(), NEVER_WORKS);
    asOwner(Effects.TENANT, "alter table audit_log add constraint shut check (false) not valid");
    try {
      assertThat(post("job:" + WORK + ":" + job + "/discard", Map.of("reason", REASON)))
          .isEqualTo(503);
      assertThat(post("event:ledger.facts:" + event + "/discard", Map.of("reason", REASON)))
          .isGreaterThanOrEqualTo(500);
    } finally {
      asOwner(Effects.TENANT, "alter table audit_log drop constraint shut");
    }

    assertThat(awaitLetter(job).state()).isEqualTo("PARKED");
    assertThat(stateOf("facts", event)).isEqualTo("PARKED");
  }

  private List<String> entriesOf(String letter) {
    return effects.in(
        Effects.TENANT,
        () ->
            database
                .sql(
                    """
                    select action || ': ' || coalesce(detail ->> 'reason', '') from audit_log
                     where detail ->> 'letter' = ? order by seq
                    """)
                .param(letter)
                .query(String.class)
                .list());
  }

  private static Message tooLarge() {
    return new Message(
        FACTS,
        ProbeApplication.NOTED,
        UUID.randomUUID(),
        null,
        Map.of("text", "x".repeat(1024 * 1024)));
  }

  private UUID parkedEvent(UUID entity, int failures) {
    UUID event = publish(List.of(Effects.message(FACTS, entity, 1, failures))).getFirst();
    awaitState("facts", event, "PARKED");
    return event;
  }

  private Letter awaitLetter(UUID message) {
    return await()
        .atMost(Duration.ofSeconds(40))
        .until(() -> maybe(message), found -> found != null);
  }

  private Letter find(UUID message) {
    Letter letter = maybe(message);
    assertThat(letter).isNotNull();
    return letter;
  }

  private Letter maybe(UUID message) {
    return list("?limit=100").items().stream()
        .filter(letter -> message.equals(letter.messageId()))
        .findFirst()
        .orElse(null);
  }

  private Letters list(String query) {
    return get(ALL + query)
        .expectStatus()
        .isOk()
        .expectBody(Letters.class)
        .returnResult()
        .getResponseBody();
  }

  private String text(String address) {
    return get(address).expectBody(String.class).returnResult().getResponseBody();
  }

  private int status(String query) {
    return get(ALL + query).returnResult().getStatus().value();
  }

  private RestTestClient.ResponseSpec get(String address) {
    return client
        .get()
        .uri(address)
        .header("Authorization", "Bearer " + SignedTokens.LOCAL.platformAdmin())
        .exchange();
  }

  private int post(String address, Map<String, String> body) {
    return client
        .post()
        .uri(ALL + "/" + address)
        .header("Authorization", "Bearer " + SignedTokens.LOCAL.platformAdmin())
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .exchange()
        .returnResult()
        .getStatus()
        .value();
  }
}
