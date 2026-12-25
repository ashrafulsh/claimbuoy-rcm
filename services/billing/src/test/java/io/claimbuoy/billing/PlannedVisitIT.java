package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.EligibilityStore;
import io.claimbuoy.billing.application.PatientStore;
import io.claimbuoy.billing.application.PayerDesk;
import io.claimbuoy.billing.application.PlannedVisitStore;
import io.claimbuoy.billing.application.PlannedVisits;
import io.claimbuoy.billing.application.PracticeStore;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.testkit.RoundTrips;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
@Import(RoundTrips.class)
class PlannedVisitIT {

  private static final String ROOT = "/api/billing/v1/";
  private static final String VISITS = ROOT + "planned-visits";
  private static final String HEADER = "practice,patient_number,visit_date\n";
  private static final LocalDate TOMORROW = LocalDate.now(ZoneOffset.UTC).plusDays(1);

  private record Person(String number, UUID coverage) {}

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RoundTrips trips;
  @Autowired private PlannedVisitStore store;
  @Autowired private EligibilityStore checks;
  @Autowired private PatientStore patients;
  @Autowired private PracticeStore practices;
  @Autowired private PayerDesk exchange;
  @Autowired private Audit audit;

  private Office office;
  private Api desk;
  private UUID practice;
  private UUID payer;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    desk = new Api(port, office.with("FRONT_DESK").token());
    practice = office.practice("QFP");
    payer =
        new Api(port, office.with("BILLING_MANAGER").token())
            .post(ROOT + "payers", PayerRuleIT.payer("ZZPAY01"))
            .id();
  }

  @Test
  void sameVisitTwice() {
    Person person = person("2026-01-01");

    assertThat(plan(person, TOMORROW).status()).isEqualTo(201);
    assertThat(plan(person, TOMORROW).problem()).isEqualTo("visit-known");
    Answer loaded =
        load(
            "QFP,%1$s,%2$s\nQFP,%1$s,%3$s\nQFP,%1$s,%3$s\n",
            person, TOMORROW, TOMORROW.plusDays(1));

    assertThat(loaded.body())
        .isEqualTo(
            JsonMapper.shared()
                .readTree("{\"badRows\":[],\"known\":2,\"planned\":1,\"refused\":0,\"rows\":3}"));
  }

  @Test
  void fileWithBadRows() {
    Person person = person("2026-01-01");
    Person later = person(TOMORROW.plusDays(5).toString());

    Answer loaded =
        load(
            "QFP,%1$s,%2$s\nXXX,%1$s,%2$s\nQFP,P99999999,%2$s\nQFP,%1$s,31.07.2026\nQFP,%1$s\nQFP,%3$s,%2$s\n",
            person, TOMORROW, later.number());

    assertThat(loaded.status()).isEqualTo(200);
    assertThat(loaded.body().path("planned").asInt()).isEqualTo(1);
    assertThat(loaded.body().path("refused").asInt()).isEqualTo(5);
    assertThat(loaded.body().path("badRows").findValuesAsString("line"))
        .containsExactly("3", "4", "5", "6", "7");
    assertThat(loaded.body().path("badRows").findValuesAsString("detail"))
        .contains(
            "No open practice has this code.",
            "No patient has this number.",
            "No coverage is valid on this day.");
  }

  @Test
  void aWrongFilePlansNothing() {
    Person person = person("2026-01-01");
    String row = "QFP," + person.number() + "," + TOMORROW + "\n";

    for (String file :
        List.of("", "a,b,c\n" + row, HEADER + row + "\"open", HEADER + row.repeat(5001))) {
      Answer refused = desk.upload(VISITS + "/imports", file);
      assertThat(refused.status()).isEqualTo(200);
      assertThat(refused.body().path("badRows").size()).isEqualTo(1);
      assertThat(refused.body().path("planned").asInt()).isZero();
    }
    assertThat(office.count("planned_visit")).isZero();
  }

  @Test
  void aVisitNeedsAValidCoverageAndAPlannableDay() {
    Person later = person(TOMORROW.plusDays(5).toString());

    assertThat(plan(later, TOMORROW).status()).isEqualTo(422);
    assertThat(plan(later, TOMORROW.minusDays(9)).status()).isEqualTo(422);
    assertThat(plan(later, TOMORROW.plusDays(6)).status()).isEqualTo(201);
  }

  @Test
  void problemsComeFirstAndPagesHoldEachVisitOnce() {
    Person active = person("2026-01-01");
    Person unknown = person("2026-01-01");
    Person ended = person("2026-01-01");
    Person waiting = person("2026-01-01");
    List.of(active, unknown, ended, waiting).forEach(one -> plan(one, TOMORROW));
    checked(active, "ACTIVE");
    checked(ended, "INACTIVE");
    checked(waiting, "PENDING");
    String list = VISITS + "?practiceId=" + practice + "&date=" + TOMORROW;

    Answer all = desk.get(list);
    Answer first = desk.get(list + "&limit=3");
    Answer rest = desk.get(list + "&limit=3&cursor=" + first.body().path("next").asString());

    assertThat(numbers(all))
        .containsExactly(ended.number(), unknown.number(), waiting.number(), active.number());
    assertThat(numbers(first)).hasSize(3);
    assertThat(numbers(rest)).containsExactly(active.number());
    assertThat(all.body().path("items").get(0).path("lastName").asString()).isEqualTo("Testerson");
    UUID visit = UUID.fromString(all.body().path("items").get(0).path("id").asString());
    assertThat(desk.send("DELETE", VISITS + "/" + visit, "").status()).isEqualTo(204);
    assertThat(desk.send("DELETE", VISITS + "/" + visit, "").status()).isEqualTo(404);
    assertThat(numbers(desk.get(list))).hasSize(3);
  }

  @Test
  void anAnswerThatComesWhileSomebodyPagesHidesNoProblem() {
    List<Person> all = IntStream.range(0, 4).mapToObj(unused -> person("2026-01-01")).toList();
    all.forEach(one -> plan(one, TOMORROW));
    String list = VISITS + "?practiceId=" + practice + "&date=" + TOMORROW + "&limit=1";
    Answer first = desk.get(list);
    checked(all.getFirst(), "ACTIVE");

    Answer second = desk.get(list + "&cursor=" + first.body().path("next").asString());

    assertThat(numbers(first)).containsExactly(all.getFirst().number());
    assertThat(numbers(second)).containsExactly(all.get(1).number());
    assertThat(desk.get(list + "&cursor=MCBYIHk").problem()).isEqualTo("cursor-invalid");
  }

  @Test
  void anAnswerAboutAnotherDayOrServiceIsNotTheOneOfTheVisit() {
    Person person = person("2026-01-01");
    plan(person, TOMORROW);
    checked(person, "ACTIVE");
    office.inside(
        () -> database.sql("update eligibility_check set on_date = on_date - 300").update());
    checked(person, "ACTIVE");
    office.inside(
        () ->
            database
                .sql(
                    "update eligibility_check set service_type = '30' where on_date > current_date - 9")
                .update());

    Answer seen = desk.get(VISITS + "?practiceId=" + practice + "&date=" + TOMORROW);

    assertThat(seen.body().path("items").get(0).has("check")).isFalse();
    assertThat(begin(TOMORROW.atTime(1, 0).atZone(ZoneId.of("America/Chicago")).toInstant(), 500))
        .isEqualTo(1);
  }

  @Test
  void aNightWithoutTheHourOfTheRunIsTakenAnHourLater() {
    office.inside(() -> database.sql("update practice set time_zone = 'Europe/London'").update());
    planAt(person("2026-01-01"), LocalDate.parse("2027-03-28"));

    assertThat(begin(Instant.parse("2027-03-28T00:00:00Z"), 500)).isZero();
    assertThat(begin(Instant.parse("2027-03-28T01:00:00Z"), 500)).isEqualTo(1);
  }

  @Test
  void eachNightTakesEveryVisitOnceWhenTheClockChanges() {
    office.inside(
        () -> database.sql("update practice set time_zone = 'America/New_York'").update());
    LocalDate first = LocalDate.parse("2027-03-13");
    IntStream.range(0, 5).forEach(days -> planAt(person("2026-01-01"), first.plusDays(days)));
    planAt(person("2026-01-01"), first.plusDays(9));

    List<Integer> nights =
        IntStream.range(0, 72)
            .mapToObj(
                hour ->
                    begin(Instant.parse("2027-03-13T00:00:00Z").plus(Duration.ofHours(hour)), 500))
            .filter(begun -> begun > 0)
            .toList();

    assertThat(nights).containsExactly(3, 1, 1);
    assertThat(office.count("eligibility_check")).isEqualTo(5);
    assertThat(jobs()).hasSize(5).containsOnly("1");
  }

  @Test
  void aSecondRunOfTheSameNightAsksNobody() {
    planAt(person("2026-01-01"), LocalDate.parse("2027-07-02"));
    Instant night = Instant.parse("2027-07-02T06:00:00Z");

    assertThat(begin(night, 500)).isEqualTo(1);
    office.inside(
        () ->
            database
                .sql("update eligibility_check set state = 'FAILED', answered_at = now()")
                .update());
    assertThat(begin(night.plusSeconds(60), 500)).isZero();
    assertThat(begin(night.plus(Duration.ofHours(1)), 500)).isZero();
  }

  @Test
  void oneNightAsksOnePayerOnlySoOften() {
    IntStream.range(0, 4)
        .forEach(unused -> planAt(person("2026-01-01"), LocalDate.parse("2027-07-02")));

    assertThat(begin(Instant.parse("2027-07-02T06:00:00Z"), 3)).isEqualTo(3);
  }

  @Test
  void manyVisitsAskAsOftenAsOne() {
    int one = rounds(1, LocalDate.parse("2027-07-02"));
    int many = rounds(50, LocalDate.parse("2027-08-02"));

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one);
  }

  private int rounds(int visits, LocalDate day) {
    List<Person> people =
        IntStream.range(0, visits).mapToObj(unused -> person("2026-01-01")).toList();
    people.forEach(person -> planAt(person, day));
    StringBuilder rows = new StringBuilder(HEADER);
    people.forEach(
        person -> rows.append("QFP,%s,%s%n".formatted(person.number(), TOMORROW.plusDays(visits))));
    return trips.during(
        () -> {
          assertThat(begin(day.atTime(6, 0).toInstant(ZoneOffset.UTC), 500)).isEqualTo(visits);
          assertThat(
                  desk.upload(VISITS + "/imports", rows.toString()).body().path("planned").asInt())
              .isEqualTo(visits);
          assertThat(
                  numbers(desk.get(VISITS + "?limit=100&practiceId=" + practice + "&date=" + day)))
              .hasSize(visits);
        });
  }

  private int begin(Instant now, int most) {
    PlannedVisits visits =
        new PlannedVisits(
            store,
            checks,
            patients,
            practices,
            exchange,
            audit,
            Clock.fixed(now, ZoneOffset.UTC),
            most);
    return office.inside(visits::beginNight);
  }

  private void planAt(Person person, LocalDate day) {
    office.inside(() -> store.add(patients.coverage(person.coverage()).orElseThrow(), day));
  }

  private void checked(Person person, String state) {
    office.inside(
        () ->
            database
                .sql(
                    """
                    insert into eligibility_check
                      (tenant_id, practice_id, coverage_id, coverage_version, service_type, on_date,
                       source, state, requested_at, answered_at)
                    select tenant_id, practice_id, id, version, 'ZA', current_date, 'PERSON', :state,
                           now(), case when :state <> 'PENDING' then now() end
                      from coverage where id = :coverage
                    """)
                .param("state", state)
                .param("coverage", person.coverage())
                .update());
  }

  private Person person(String first) {
    Answer added =
        desk.post(
            ROOT + "patients",
            Map.of(
                "practiceId",
                practice,
                "details",
                PatientIT.details("Wobble", "Testerson", "1980-02-29"),
                "anywayBecause",
                "a test",
                "coverages",
                List.of(CoverageIT.coverage(payer, 1, "ZZM0000001", first, null))));
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    UUID coverage =
        office.inside(
            () ->
                database
                    .sql("select id from coverage where patient_id = ?")
                    .param(added.id())
                    .query(UUID.class)
                    .single());
    return new Person(added.body().path("number").asString(), coverage);
  }

  private Answer plan(Person person, LocalDate day) {
    return desk.post(VISITS, Map.of("coverageId", person.coverage(), "visitDate", day.toString()));
  }

  private Answer load(String rows, Person person, Object... more) {
    return desk.upload(
        VISITS + "/imports", HEADER + rows.formatted(person.number(), more[0], more[1]));
  }

  private static List<String> numbers(Answer list) {
    return list.body()
        .path("items")
        .valueStream()
        .map(item -> item.path("patientNumber").asString())
        .toList();
  }

  private List<String> jobs() {
    return office.inside(
        () ->
            database
                .sql(
                    "select headers ->> 'priority' from outbox where destination = 'cb.edi.inquiry'")
                .query(String.class)
                .list());
  }
}
