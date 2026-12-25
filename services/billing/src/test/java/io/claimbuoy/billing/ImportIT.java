package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.testkit.RoundTrips;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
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
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
@Import(RoundTrips.class)
class ImportIT {

  private static final String VISITS = AuthOffice.ROOT + "encounters";
  private static final String HEADER =
      "practice,patient_number,provider_npi,service_date,diagnoses,code,modifiers,units,charge\n";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RoundTrips trips;

  private AuthOffice clinic;
  private Api coder;
  private String patient;

  @BeforeEach
  void openAnOffice() {
    clinic = new AuthOffice(database, transactions, port, "NONE");
    coder = new Api(port, clinic.office.with("CODER").token());
    patient =
        clinic.office.inside(
            () -> database.sql("select number from patient").query(String.class).single());
  }

  @Test
  void theRowsOfOneVisitBecomeOneOpenVisit() {
    Answer loaded =
        load(
            row(1, "ZZD01 ZZD02", "ZZ101", "25 LT", "2", "150.00"),
            row(1, "ZZD02", "ZZ102", "", "1", "7.5"));

    assertThat(counts(loaded)).containsExactly(2, 1, 0, 0);
    JsonNode row = list().path("items").path(0);
    JsonNode visit = coder.get(VISITS + "/" + row.path("id").asString()).body();
    assertThat(visit.path("state").asString()).isEqualTo("OPEN");
    assertThat(visit.path("diagnoses").valueStream().map(JsonNode::asString))
        .containsExactly("ZZD01", "ZZD02");
    assertThat(visit.path("lines").findValuesAsString("chargeCents"))
        .containsExactly("15000", "750");
    assertThat(visit.path("lines").path(0).path("modifiers").toString())
        .isEqualTo("[\"25\",\"LT\"]");
    assertThat(visit.path("lines").path(0).path("pointers").toString()).isEqualTo("[1,2]");
    assertThat(visit.path("lines").path(1).path("pointers").toString()).isEqualTo("[2]");
  }

  @Test
  void oneBadRowKeepsOtherEncounters() {
    String right = row(1, "ZZD01", "ZZ101", "", "1", "150.00");
    String sibling = row(2, "ZZD01", "ZZ101", "", "1", "150.00");
    Answer loaded =
        load(
            right,
            sibling,
            row(2, "ZZD01", "ZZ101", "", "1", "1e3"),
            row(3, "ZZD01", "ZZ101", "", "0", "1.00"),
            row(4, "ZZD01", "ZZ101", "", "1", "\"1,000.00\""),
            row(5, "ZZD01 ZZD02 ZZD03 ZZD04 ZZD05", "ZZ101", "", "1", "1.00"),
            row(6, "ZZD01", "ZZ101", "", "1", "1.00").replace(patient, "P99999999"),
            row(7, "ZZD01", "ZZ101", "", "1", "1.00").replace("QFP", "XXX"),
            row(8, "ZZD01", "ZZ101", "", "1", "1.00").replace("9000000015", "9000000023"),
            row(-3, "ZZD01", "ZZ101", "", "1", "1.00"),
            "QFP," + patient + "\n");

    assertThat(loaded.body().path("badRows").findValuesAsString("line"))
        .as("%s", loaded.body())
        .containsExactly("4", "5", "6", "7", "8", "9", "10", "11", "12");
    assertThat(counts(loaded)).containsExactly(11, 1, 0, 9);
    assertThat(clinic.office.count("encounter")).isEqualTo(1);
  }

  @Test
  void aRowWithASignThatNoTextHoldsIsRefusedAlone() {
    String right = row(1, "ZZD01", "ZZ101", "", "1", "150.00");
    Answer loaded =
        load(
            right,
            row(2, "ZZD01", "ZZ101", "", "1", "1.00").replace("QFP", "Q\0P"),
            row(3, "ZZD01", "ZZ101", "", "1", "1.00").replace(patient, "P\0"),
            row(4, "ZZD01", "ZZ101", "", "1", "1.00").replace("9000000015", "90000\u000000015"));

    assertThat(loaded.body().path("badRows").findValuesAsString("line"))
        .containsExactly("3", "4", "5");
    assertThat(counts(loaded)).containsExactly(4, 1, 0, 3);
  }

  @Test
  void sameFileTwiceAddsNothing() {
    String[] rows =
        IntStream.range(0, 40)
            .mapToObj(day -> row(day, "ZZD01", "ZZ101", "", "1", "150.00"))
            .toArray(String[]::new);

    List<Answer> both = Api.together(2, () -> load(rows));

    assertThat(both.stream().mapToInt(one -> one.body().path("added").asInt()).sum()).isEqualTo(40);
    assertThat(both.stream().mapToInt(one -> one.body().path("known").asInt()).sum()).isEqualTo(40);
    assertThat(counts(load(rows))).containsExactly(40, 0, 40, 0);
    assertThat(clinic.office.count("charge_line")).isEqualTo(40);
  }

  @Test
  void aWrongFileAddsNothing() {
    String row = row(1, "ZZD01", "ZZ101", "", "1", "150.00");
    for (String file :
        List.of("", "a,b,c\n" + row, HEADER + row + "\"open", HEADER + row.repeat(5001))) {
      Answer refused = coder.upload(VISITS + "/imports", file);
      assertThat(refused.status()).isEqualTo(200);
      assertThat(refused.body().path("badRows").size()).isEqualTo(1);
    }
    assertThat(counts(load(row.repeat(51)))).containsExactly(51, 0, 0, 1);
    assertThat(clinic.office.count("encounter")).isZero();
    assertThat(clinic.desk.upload(VISITS + "/imports", HEADER + row).status()).isEqualTo(403);
  }

  @Test
  void aLargeFileAsksAsOftenAsASmallOne() {
    load(row(501, "ZZD01", "ZZ101", "", "1", "150.00"));
    int one = trips.during(() -> load(row(500, "ZZD01", "ZZ101", "", "1", "150.00")));
    int many =
        trips.during(
            () ->
                load(
                    IntStream.range(0, 400)
                        .mapToObj(day -> row(day, "ZZD01", "ZZ101", "", "1", "150.00"))
                        .toArray(String[]::new)));

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one);
  }

  private String row(
      int daysAgo, String diagnoses, String code, String modifiers, String units, String charge) {
    return String.join(
            ",",
            "QFP",
            patient,
            "9000000015",
            clinic.today.minusDays(daysAgo).toString(),
            diagnoses,
            code,
            modifiers,
            units,
            charge)
        + "\n";
  }

  private Answer load(String... rows) {
    Answer loaded =
        coder.upload(
            VISITS + "/imports", HEADER + Arrays.stream(rows).collect(Collectors.joining()));
    assertThat(loaded.status()).as("%s", loaded.body()).isEqualTo(200);
    return loaded;
  }

  private static List<Integer> counts(Answer loaded) {
    return List.of("rows", "added", "known", "refused").stream()
        .map(name -> loaded.body().path(name).asInt())
        .toList();
  }

  private JsonNode list() {
    return coder.get(VISITS + "?practiceId=" + clinic.practice).body();
  }
}
