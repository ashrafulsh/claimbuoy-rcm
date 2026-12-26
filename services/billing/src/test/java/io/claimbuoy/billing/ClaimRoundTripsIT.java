package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.billing.application.SilenceWatch;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.testkit.RoundTrips;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
@Import(RoundTrips.class)
class ClaimRoundTripsIT {

  private static final int AUDIT = 2;
  private static final int CHUNK = 6;

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RoundTrips trips;
  @Autowired private RuleSets rules;
  @Autowired private SilenceWatch watch;
  @Autowired private List<EventReader> readers;

  private static final Map<String, Object> REJECTED =
      Map.of("stage", "SYNTAX", "code", "R", "issues", List.of("CLM @22:2 1"));

  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
    office.queued(office.claim(line("ZZ101", 1)));
  }

  @Test
  void fiftyClaimsAreSentAnsweredAndListedAsOneIs() {
    UUID alone = office.copies(1)[0];
    int one = count(202, () -> office.send(alone));
    int listed = listing(1);
    int told = trips.during(() -> office.tell("BatchSent", batchOf(alone), Map.of()));
    UUID[] all = office.copies(50);
    int many = count(202, () -> office.send(all));
    String seen = String.join("\n", trips.seen());
    int toldAll = trips.during(() -> office.tell("BatchSent", batchOf(all[0]), Map.of()));

    assertThat(many).as(seen).isEqualTo(one).isLessThanOrEqualTo(13 + AUDIT);
    assertThat(toldAll).as("%s", String.join("\n", trips.seen())).isEqualTo(told);
    assertThat(listing(100)).isEqualTo(listed).isLessThanOrEqualTo(1 + AUDIT);
    assertThat(String.join("\n", trips.seen())).doesNotContain("content_enc");
  }

  @Test
  void eachFiveHundredClaimsCostSixStatements() {
    UUID[] few = office.copies(500);
    int oneChunk = count(202, () -> office.send(few));
    UUID[] many = office.copies(501);

    int twoChunks = count(202, () -> office.send(many));

    assertThat(twoChunks - oneChunk).as("%s", String.join("\n", trips.seen())).isBetween(1, CHUNK);
    assertThat(
            office.rows(
                "select distinct state from claim where id = any('{%s}')"
                    .formatted(String.join(",", Arrays.stream(many).map(UUID::toString).toList()))))
        .containsExactly("QUEUED");
    assertThat(office.batch(batchOf(many[0]))).isEqualTo("QUEUED 501 501 0 0");
  }

  @Test
  void fiftyClaimsAreLeftOutAsOneIs() {
    UUID alone = office.copies(1)[0];
    UUID first = office.queued(alone);
    int one = trips.during(() -> office.omit(first, "patient", "EMPTY", alone));
    UUID[] all = office.copies(50);
    UUID batch = office.queued(all);
    int names = trips.during(() -> office.newest(all[0]));

    int many = trips.during(() -> office.omit(batch, "patient", "EMPTY", all));

    assertThat(many - all.length * names)
        .as("%s", String.join("\n", trips.seen()))
        .isEqualTo(one - names);
  }

  @Test
  void fiftyAnswersAreSettledAsOneIs() {
    office.listStatuses();
    UUID[] alone = office.copies(1);
    office.queued(alone);
    Event[] single = rejects(alone);
    int one = trips.during(() -> office.tell(single));
    UUID[] all = office.copies(50);
    office.queued(all);
    Event[] many = rejects(all);

    int told = trips.during(() -> office.tell(many));

    assertThat(told)
        .as("%s", String.join("\n", trips.seen()))
        .isEqualTo(one)
        .isLessThanOrEqualTo(7 + 2);
    assertThat(
            office.rows(
                "select state || ' ' || count(*) from claim where state = 'REJECTED' group by state"))
        .containsExactly("REJECTED 51");
  }

  private Event[] rejects(UUID... claims) {
    return Stream.of(claims)
        .map(
            one ->
                office.answer(
                    office.newest(one), Map.of(), ClaimOffice.status("ZZA3", "ZZS01", "IL")))
        .toArray(Event[]::new);
  }

  @Test
  void theWatchAndTheAnswersCostTheSameForFiftyClaims() {
    office.listStatuses();
    atThePayer(office.copies(1));
    int one = trips.during(this::look);
    Event[] single = told();
    int answered = trips.during(() -> office.tell(single));
    atThePayer(office.copies(50));

    int many = trips.during(this::look);
    String seen = String.join("\n", trips.seen());
    Event[] all = told();
    int answers = trips.during(() -> office.tell(all));

    assertThat(all).hasSize(50);
    assertThat(many).as(seen).isEqualTo(one).isLessThanOrEqualTo(4);
    assertThat(answers)
        .as("%s", String.join("\n", trips.seen()))
        .isEqualTo(answered)
        .isLessThanOrEqualTo(3);
  }

  private void atThePayer(UUID... claims) {
    office.tell("BatchSent", office.queued(claims), Map.of());
    office.tell(
        Stream.of(claims)
            .map(
                one ->
                    office.answer(
                        office.newest(one),
                        Map.of("payerClaimNumber", "ZZPCN1"),
                        ClaimOffice.status("ZZA2", "ZZS02", "")))
            .toArray(Event[]::new));
    office.clinic.change(
        "update claim set state_at = state_at - interval '22 days' where state = 'ACCEPTED_BY_PAYER'");
  }

  private void look() {
    office.clinic.office.inside(
        () -> {
          watch.look();
          return null;
        });
  }

  private Event[] told() {
    return office.rows("select id from status_inquiry where state = 'QUEUED'").stream()
        .map(
            one ->
                office.reported(
                    UUID.fromString(one),
                    ClaimOffice.said(Map.of(), ClaimOffice.status("ZZP1", "ZZS02", ""))))
        .toArray(Event[]::new);
  }

  @Test
  void aRejectedFileCostsTheSameForFiftyClaims() {
    UUID alone = office.copies(1)[0];
    UUID first = office.queued(alone);
    int one = trips.during(() -> office.tell("BatchRejected", first, REJECTED));
    UUID second = office.queued(office.copies(50));

    int many = trips.during(() -> office.tell("BatchRejected", second, REJECTED));

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one);
  }

  @Test
  void theDeadlinesAreReadAtOnce() {
    String list = AuthOffice.ROOT + "deadlines?practiceId=" + office.clinic.practice + "&limit=";
    int one = count(200, () -> office.biller.get(list + 1));
    office.claim(line("ZZ102", 1));

    assertThat(count(200, () -> office.biller.get(list + 50)))
        .isEqualTo(one)
        .isLessThanOrEqualTo(1 + AUDIT);
  }

  private int listing(int rows) {
    return count(
        200,
        () ->
            office.biller.get(
                ClaimOffice.CLAIMS + "?practiceId=" + office.clinic.practice + "&limit=" + rows));
  }

  private int count(int status, Supplier<Answer> call) {
    return trips.during(() -> assertThat(call.get().status()).isEqualTo(status));
  }

  private UUID batchOf(UUID claim) {
    return office.scrub.ask(
        "select batch_id from claim_submission where claim_id = '%s'".formatted(claim), UUID.class);
  }
}
