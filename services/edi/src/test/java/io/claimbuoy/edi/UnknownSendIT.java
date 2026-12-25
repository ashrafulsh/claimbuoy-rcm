package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.Files;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.awaitility.Awaitility;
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
class UnknownSendIT {

  private static final String STATUS = "GET in/status?isa=000000001";

  @Autowired private Desk desk;
  @Autowired private Files files;
  @Autowired private JdbcClient database;

  private Office office;

  @BeforeEach
  void prepareAnAnswer() {
    office = desk.open();
    Desk.inside(
        office.tenant(),
        () ->
            files.upload(
                office.partner(), "a.txt", new ByteArrayInputStream(Desk.answer(7, "0001", true))));
    desk.untilRead(office);
    assertThat(outgoing().get("state")).isEqualTo("PREPARED");
  }

  @Test
  void theAnswerIsSentAsItWasStored() {
    desk.poll(office);

    assertThat(outgoing().get("state")).isEqualTo("SENT");
    assertThat(office.mailbox().stored).containsOnlyKeys("000000001");
    assertThat(new String(office.mailbox().stored.get("000000001")))
        .contains("TA1*000000007*261225*1015*A*000~");
    assertThat(StubPartner.sha256(office.mailbox().stored.get("000000001"))).isEqualTo(hash());
  }

  @Test
  void asksBeforeSendingAgain() {
    office.mailbox().delayTheNextPut(true);
    CountDownLatch held = office.mailbox().heldPut;

    desk.poll(office);
    assertThat(outgoing().get("state")).isEqualTo("UNKNOWN");
    desk.poll(office);
    held.countDown();

    assertThat(outgoing().get("state")).isEqualTo("SENT");
    assertThat(office.mailbox().calls).contains(STATUS);
    assertThat(office.mailbox().puts()).isEqualTo(1);
  }

  @Test
  void slowPartnerStoresLater() {
    office.mailbox().delayTheNextPut(false);
    CountDownLatch held = office.mailbox().heldPut;

    desk.poll(office);
    assertThat(outgoing().get("state")).isEqualTo("UNKNOWN");
    desk.poll(office);
    held.countDown();

    assertThat(outgoing().get("state")).isEqualTo("SENT");
    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> office.mailbox().receipts.size() == 2);
    assertThat(office.mailbox().bodies).containsExactly(hash(), hash());
    assertThat(office.mailbox().receipts.getFirst()).isEqualTo(office.mailbox().receipts.getLast());
    assertThat(StubPartner.sha256(office.mailbox().stored.get("000000001"))).isEqualTo(hash());
  }

  @Test
  void twoWorkers() {
    IntakeIT.together(4, () -> desk.poll(office));

    assertThat(outgoing().get("state")).isEqualTo("SENT");
    assertThat(office.mailbox().puts()).isEqualTo(1);
  }

  @Test
  void aRefusalForGoodIsHeldAndNotRepeated() {
    office.mailbox().stored.put("000000001", new byte[] {1});

    desk.poll(office);
    desk.poll(office);

    assertThat(outgoing().get("state")).isEqualTo("QUARANTINED");
    assertThat(outgoing().get("reason")).isEqualTo("REFUSED_BY_PARTNER");
    assertThat(office.mailbox().puts()).isEqualTo(1);
  }

  @Test
  void aPartnerThatIsDownKeepsTheFileAndTheTrouble() {
    office.mailbox().refuseWith = 503;
    desk.poll(office);

    assertThat(outgoing().get("state")).isEqualTo("PREPARED");
    assertThat(trouble()).isEqualTo("the partner answered with 503");

    office.mailbox().refuseWith = 0;
    desk.poll(office);

    assertThat(outgoing().get("state")).isEqualTo("SENT");
    assertThat(trouble()).isNull();
  }

  private Map<String, Object> outgoing() {
    List<Map<String, Object>> rows =
        desk.files(office).stream().filter(row -> row.get("direction").equals("OUT")).toList();
    assertThat(rows).hasSize(1);
    return rows.getFirst();
  }

  private String hash() {
    return desk.read(
        office,
        () ->
            database
                .sql("select encode(sha256, 'hex') from raw_file where direction = 'OUT'")
                .query(String.class)
                .single());
  }

  private String trouble() {
    return desk.read(
        office,
        () ->
            (String)
                database.sql("select trouble from partner").query().singleRow().get("trouble"));
  }
}
