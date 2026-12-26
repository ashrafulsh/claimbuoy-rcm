package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.billing.application.ScrubStore;
import io.claimbuoy.testkit.RoundTrips;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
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
class ScrubRoundTripsIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RoundTrips trips;
  @Autowired private RuleSets rules;
  @Autowired private ScrubStore store;

  private ScrubOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ScrubOffice(database, transactions, port, rules);
    office.clinic.listEdits();
    office.checked(office.opened(line("ZZ101", 1)));
  }

  @Test
  void aVisitOfFiftyLinesAsksAsOftenAsOneOfOneLine() {
    UUID small = office.opened(line("ZZ301", 1));
    UUID big =
        office.opened(IntStream.range(0, 50).mapToObj(at -> line("ZZ" + (301 + at), 9)).toArray());

    int one = count(() -> office.coder.send("POST", scrub(small), ""));
    int many = count(() -> office.coder.send("POST", scrub(big), ""));

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one).isBetween(1, 13);
  }

  @Test
  void theWorklistAndAChunkOfVisitsAskOnce() {
    List<UUID> visits =
        IntStream.range(0, 20).mapToObj(at -> office.finished(line("ZZ301", 1))).toList();
    String list =
        AuthOffice.ROOT + "scrub-findings?practiceId=" + office.clinic.practice + "&limit=";

    assertThat(count(() -> office.coder.get(list + 50)))
        .isEqualTo(count(() -> office.coder.get(list + 1)));
    assertThat(facts(visits)).isEqualTo(facts(visits.subList(0, 1))).isLessThanOrEqualTo(8);
  }

  private int facts(List<UUID> visits) {
    return trips.during(
        () ->
            office.clinic.office.inside(
                () -> assertThat(store.facts(visits)).hasSize(visits.size())));
  }

  private int count(Supplier<Answer> call) {
    return trips.during(() -> assertThat(call.get().status()).isEqualTo(200));
  }

  private static String scrub(UUID visit) {
    return ScrubOffice.VISITS + "/" + visit + "/scrub";
  }
}
