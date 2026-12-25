package io.claimbuoy.edi;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.FileStore;
import io.claimbuoy.edi.application.Files;
import io.claimbuoy.edi.application.Polls;
import io.claimbuoy.edi.domain.RawFile;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest
@ContextConfiguration(initializers = EdiServices.class)
@Import(Desk.class)
class IntakeIT {

  @Autowired private Desk desk;
  @Autowired private Files files;
  @Autowired private Polls polls;
  @Autowired private FileStore store;
  @Autowired private JdbcClient database;

  private Office office;

  @BeforeEach
  void openAnOffice() {
    office = desk.open();
  }

  @Test
  void sameBytesTwiceProcessedOnce() {
    byte[] file = Desk.answer(7, "0001");
    office.mailbox().offer("a", file);
    office.mailbox().offer("b", file);

    desk.poll(office);
    desk.untilRead(office);

    List<Map<String, Object>> stored = desk.files(office);
    assertThat(stored)
        .extracting(row -> row.get("state"))
        .containsOnly("PROCESSED", "DUPLICATE_FILE");
    assertThat(stored).hasSize(2);
    Map<String, Object> first = with(stored, "PROCESSED");
    assertThat(with(stored, "DUPLICATE_FILE").get("duplicate_of")).isEqualTo(first.get("id"));
    assertThat(stored).extracting(row -> row.get("confirmed_at")).doesNotContainNull();
    assertThat(desk.count(office, "interchange")).isEqualTo(1);
    assertThat(desk.count(office, "raw_chunk")).isEqualTo(1);
    assertThat(office.mailbox().confirmed).containsExactlyInAnyOrder("a", "b");
  }

  @Test
  void reusedControlNumberIsQuarantinedUntilAPersonReleasesIt() {
    office.mailbox().offer("a", Desk.answer(7, "0001"));
    desk.poll(office);
    desk.untilRead(office);
    office.mailbox().offer("b", Desk.answer(7, "0002"));
    desk.poll(office);
    desk.untilRead(office);

    Map<String, Object> held = with(desk.files(office), "QUARANTINED");
    assertThat(held.get("reason")).isEqualTo("CONTROL_NUMBER_REUSED");
    assertThat(desk.count(office, "ack_result")).isEqualTo(1);

    release(held);
    desk.untilRead(office);

    assertThat(desk.states(office)).containsExactly("PROCESSED", "PROCESSED");
    assertThat(desk.count(office, "ack_result")).isEqualTo(2);
  }

  @Test
  void twoWorkersSameFile() {
    office.mailbox().offer("a", Desk.answer(7, "0001"));

    together(4, () -> desk.poll(office));
    desk.untilRead(office);

    assertThat(desk.states(office)).containsExactly("PROCESSED");
    assertThat(desk.count(office, "interchange")).isEqualTo(1);
    assertThat(desk.count(office, "raw_chunk")).isEqualTo(1);
  }

  @Test
  void confirmOnlyAfterCommit() {
    List<Long> storedAtConfirm = new CopyOnWriteArrayList<>();
    office.mailbox().atConfirm = id -> storedAtConfirm.add(desk.count(office, "raw_file"));
    office.mailbox().offer("a", Desk.answer(7, "0001"));

    office.mailbox().cutAfter = 100;
    desk.poll(office);

    assertThat(desk.states(office)).isEmpty();
    assertThat(desk.count(office, "raw_chunk")).isZero();
    assertThat(desk.count(office, "raw_arrival")).isZero();
    assertThat(office.mailbox().confirmed).isEmpty();

    office.mailbox().cutAfter = -1;
    desk.poll(office);

    assertThat(storedAtConfirm).containsExactly(1L);
    assertThat(desk.count(office, "raw_file")).isEqualTo(1);
  }

  @Test
  void noTransactionIsOpenWhileAPartnerIsSlow() {
    office.mailbox().offer("a", new byte[3 * 1024 * 1024]);
    AtomicLong open = new AtomicLong(-1);
    office.mailbox().halfWay =
        () ->
            open.set(
                desk.read(
                    office,
                    () ->
                        database
                            .sql(
                                """
                                select count(*) from pg_stat_activity
                                 where state = 'idle in transaction' and datname = current_database()
                                """)
                            .query(Long.class)
                            .single()));

    desk.poll(office);

    assertThat(open).hasValue(0);
    assertThat(desk.count(office, "raw_file")).isEqualTo(1);
    assertThat(desk.count(office, "raw_arrival")).isZero();
  }

  @Test
  void whatACrashLeftIsRemovedLater() {
    UUID left = UUID.randomUUID();
    desk.read(
        office,
        () ->
            database
                .sql(
                    """
                    with one as (
                      insert into raw_arrival (raw_file_id, tenant_id, started_at)
                      values (:file, :tenant, now() - interval '2 hours'))
                    insert into raw_chunk (raw_file_id, no, tenant_id, data)
                    values (:file, 0, :tenant, '\\x00')
                    """)
                .param("file", left)
                .param("tenant", office.tenant())
                .update());

    Desk.inside(
        office.tenant(),
        () -> {
          polls.begin();
          return null;
        });

    assertThat(desk.count(office, "raw_chunk")).isZero();
    assertThat(desk.count(office, "raw_arrival")).isZero();
  }

  @Test
  void aLostConfirmIsRepeatedWithoutTakingTheFileAgain() {
    office.mailbox().offer("a", Desk.answer(7, "0001"));
    office.mailbox().atConfirm =
        id -> {
          throw new IllegalStateException("the line broke");
        };
    desk.poll(office);
    office.mailbox().atConfirm = id -> {};

    desk.poll(office);
    desk.untilRead(office);

    assertThat(desk.states(office)).containsExactly("PROCESSED");
    assertThat(office.mailbox().calls).containsOnlyOnce("GET out/a");
    assertThat(office.mailbox().confirmed).containsExactly("a");
  }

  @Test
  void whatIsTooLargeIsNotKeptAndNotAskedForAgain() {
    office.mailbox().offer("a", new byte[50 * 1024 * 1024 + 1]);
    office.mailbox().offer("b", Desk.answer(7, "0001"));

    desk.poll(office);
    desk.poll(office);
    desk.untilRead(office);

    assertThat(with(desk.files(office), "QUARANTINED").get("reason")).isEqualTo("TOO_LARGE");
    assertThat(desk.count(office, "raw_chunk")).isEqualTo(1);
    assertThat(office.mailbox().calls).containsOnlyOnce("GET out/a");
    assertThat(office.mailbox().confirmed).containsExactly("b");
  }

  @Test
  void otherBytesThanAnnouncedAreNeitherKeptNorConfirmed() {
    office.mailbox().offer("a", Desk.answer(7, "0001"));
    office.mailbox().altered.add("a");

    desk.poll(office);

    assertThat(desk.states(office)).isEmpty();
    assertThat(desk.count(office, "raw_chunk")).isZero();
    assertThat(office.mailbox().confirmed).isEmpty();
    assertThat(trouble()).isEqualTo("the partner sent other bytes than it had announced");

    office.mailbox().altered.clear();
    desk.poll(office);

    assertThat(office.mailbox().confirmed).containsExactly("a");
  }

  @Test
  void anOfferThatFailsDoesNotStopTheOthers() {
    office.mailbox().offer("a", Desk.answer(7, "0001"));
    office.mailbox().offer("b", Desk.answer(8, "0001"));
    office.mailbox().offer("c", Desk.answer(9, "0001"));
    office.mailbox().failing.add("a");

    desk.poll(office);

    assertThat(office.mailbox().confirmed).containsExactlyInAnyOrder("b", "c");
    assertThat(trouble()).isEqualTo("the partner answered with 500");
  }

  @Test
  void anAnswerWithoutAnEndIsGivenUp() {
    office.mailbox().endless = true;

    assertTimeoutPreemptively(Duration.ofSeconds(10), () -> desk.poll(office));

    assertThat(trouble()).contains("cannot be reached");
  }

  @Test
  void twoReasonsAreReleasedOneAfterTheOther() {
    byte[] foreign =
        new String(Desk.answer(8, "0001"), US_ASCII)
            .replace("PAYERSIM ", "SOMEBODY ")
            .getBytes(US_ASCII);
    byte[] again = new String(foreign, US_ASCII).replace("0001", "0002").getBytes(US_ASCII);
    for (byte[] file : List.of(foreign, again)) {
      upload(file);
      desk.untilRead(office);
      release(with(desk.files(office), "QUARANTINED"));
      desk.untilRead(office);
    }

    Map<String, Object> held = with(desk.files(office), "QUARANTINED");
    assertThat(held.get("reason")).isEqualTo("CONTROL_NUMBER_REUSED");
    release(held);
    desk.untilRead(office);

    assertThat(desk.states(office)).containsExactly("PROCESSED", "PROCESSED");
  }

  @Test
  void aReadingThatStoppedIsTriedAgainAndThenGivenUp() {
    UUID file = desk.received(office, Desk.answer(7, "0001"));
    for (int time = 1; time <= 3; time++) {
      desk.read(
          office,
          () ->
              database
                  .sql(
                      """
                      update raw_file set state = 'PROCESSING', lease_token = gen_random_uuid(),
                             lease_until = now() - interval '4 minutes'
                      """)
                  .update());
      desk.read(office, () -> store.interrupted(Instant.now().minus(Duration.ofMinutes(3))));
      assertThat(desk.states(office)).containsExactly(time < 3 ? "RECEIVED" : "QUARANTINED");
    }

    release(with(desk.files(office), "QUARANTINED"));
    desk.untilRead(office);
    assertThat(desk.states(office)).containsExactly("PROCESSED");
    assertThat(desk.files(office).getFirst().get("id")).isEqualTo(file);
  }

  @Test
  void aReadingThatFailedCanBeTakenUpAtOnce() {
    byte[] hash = HexFormat.of().parseHex(StubPartner.sha256(Desk.answer(7, "0001")));
    UUID file = desk.received(office, Desk.answer(7, "0001"));
    desk.read(office, () -> database.sql("update raw_file set sha256 = sha256('other')").update());

    assertThatThrownBy(() -> desk.process(office, file)).isInstanceOf(RuntimeException.class);

    desk.read(
        office,
        () -> database.sql("update raw_file set sha256 = :hash").param("hash", hash).update());
    desk.process(office, file);
    assertThat(desk.states(office)).containsExactly("PROCESSED");
  }

  @Test
  void aSetThatNoAnswerCanNameHoldsTheFile() {
    office
        .mailbox()
        .offer(
            "a",
            new String(Desk.answer(7, "0001"), US_ASCII)
                .replace("*5*X*", "*0*X*")
                .replace("GE*1*5~", "GE*1*0~")
                .getBytes(US_ASCII));

    desk.poll(office);
    desk.untilRead(office);

    assertThat(with(desk.files(office), "QUARANTINED").get("reason")).isEqualTo("UNREADABLE");
  }

  @Test
  void nameOfThePartnerIsOnlyText() {
    office.mailbox().offer("a", Desk.answer(7, "0001"));
    office.mailbox().names.put("a", "../../etc/passwd\nforged line");

    desk.poll(office);

    assertThat(desk.files(office))
        .extracting(row -> row.get("partner_file_name"))
        .containsExactly("../../etc/passwd?forged line");
  }

  @Test
  void aBrokenFileAndOneOfSomebodyElseAreHeld() {
    byte[] whole = Desk.answer(7, "0001");
    office.mailbox().offer("a", Arrays.copyOf(whole, whole.length / 2));
    office
        .mailbox()
        .offer(
            "b",
            new String(Desk.answer(8, "0001"), US_ASCII)
                .replace("PAYERSIM ", "SOMEBODY ")
                .getBytes(US_ASCII));
    office.mailbox().offer("c", new byte[0]);

    desk.poll(office);
    desk.untilRead(office);

    assertThat(desk.files(office))
        .extracting(row -> row.get("reason"))
        .containsExactlyInAnyOrder("UNREADABLE", "WRONG_PARTNER", "UNREADABLE");
    assertThat(desk.count(office, "interchange")).isZero();
  }

  @Test
  void manyFilesAreTakenInOneRound() {
    IntStream.range(0, 60)
        .forEach(
            number ->
                office
                    .mailbox()
                    .offer("f%02d".formatted(number), Desk.answer(100 + number, "0001")));

    desk.poll(office);
    desk.untilRead(office);

    assertThat(desk.states(office)).hasSize(60).containsOnly("PROCESSED");
    assertThat(office.mailbox().offers).isEmpty();
  }

  @Test
  void aFileFromAPersonGoesTheSameWay() {
    byte[] file = Desk.answer(7, "0001");

    RawFile first = upload(file);
    RawFile second = upload(file);
    desk.untilRead(office);

    assertThat(second.state()).isEqualTo(RawFile.State.DUPLICATE_FILE);
    assertThat(second.duplicateOf()).isEqualTo(first.id());
    assertThat(desk.states(office)).containsExactly("PROCESSED", "DUPLICATE_FILE");
  }

  private String trouble() {
    return desk.read(
        office,
        () ->
            (String)
                database.sql("select trouble from partner").query().singleRow().get("trouble"));
  }

  private RawFile upload(byte[] file) {
    return Desk.inside(
        office.tenant(),
        () -> files.upload(office.partner(), "by-hand.txt", new ByteArrayInputStream(file)));
  }

  private void release(Map<String, Object> held) {
    Desk.inside(
        office.tenant(),
        () -> files.release((UUID) held.get("id"), "The partner confirmed it by phone"));
  }

  private static Map<String, Object> with(List<Map<String, Object>> stored, String state) {
    return stored.stream().filter(row -> row.get("state").equals(state)).findFirst().orElseThrow();
  }

  static void together(int times, Runnable work) {
    List<CompletableFuture<Void>> running = new ArrayList<>();
    IntStream.range(0, times).forEach(one -> running.add(CompletableFuture.runAsync(work)));
    running.forEach(CompletableFuture::join);
  }
}
