package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class CoverageIT {

  private static final String ROOT = "/api/billing/v1/";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Office office;
  private Api api;
  private UUID payer;
  private String list;

  @BeforeEach
  void registerAPatient() {
    office = new Office(database, transactions);
    api = new Api(port, office.with("FRONT_DESK").token());
    payer =
        new Api(port, office.with("BILLING_MANAGER").token())
            .post(ROOT + "payers", PayerRuleIT.payer("ZZPAY01"))
            .id();
    UUID patient =
        api.post(
                ROOT + "patients",
                Map.of(
                    "practiceId",
                    office.practice("QFP"),
                    "details",
                    PatientIT.details("Wobble", "Testerson", "1980-02-29"),
                    "coverages",
                    List.of()))
            .id();
    list = ROOT + "patients/" + patient + "/coverages";
  }

  @Test
  void sameOrderOverlapRefused() {
    assertThat(add(1, "2026-01-01", "2026-06-30").status()).isEqualTo(201);

    Answer overlapping = add(1, "2026-06-01", null);

    assertThat(overlapping.problem()).isEqualTo("coverage-overlaps");
    assertThat(overlapping.body().path("errors").findValuesAsString("pointer"))
        .containsExactly("#/order");
    assertThat(add(1, "2026-07-01", null).status()).isEqualTo(201);
    assertThat(add(2, "2026-06-01", null).status()).isEqualTo(201);
  }

  @Test
  void onlyOneOfManyTakesAPlace() {
    List<Answer> answers = Api.together(6, () -> add(1, "2026-01-01", null));

    assertThat(answers).extracting(Answer::status).containsOnlyOnce(201).containsOnly(201, 422);
  }

  @Test
  void aCrowdNeverWaitsForEachOtherInACircle() {
    for (int year = 2001; year <= 2020; year++) {
      String first = year + "-01-01";
      String last = year + "-12-31";

      List<Answer> answers = Api.together(12, () -> add(1, first, last));

      assertThat(answers).extracting(Answer::status).containsOnlyOnce(201).containsOnly(201, 422);
    }
  }

  @Test
  void aNewMemberIdBeginsANewCoverage() {
    Answer old = add(1, "2026-01-01", "2026-12-31");
    String next = ROOT + "coverages/" + old.id() + "/successor";

    Answer early = replace(next, old.tag(), coverage(payer, 1, "ZZM7", "2026-01-01", null));
    Answer elsewhere = replace(next, old.tag(), coverage(payer, 2, "ZZM7", "2026-07-01", null));
    Answer fresh = replace(next, old.tag(), coverage(payer, 1, "ZZM7", "2026-07-01", null));
    Answer late = replace(next, old.tag(), coverage(payer, 1, "ZZM8", "2026-08-01", null));

    assertThat(early.status()).isEqualTo(422);
    assertThat(elsewhere.status()).isEqualTo(422);
    assertThat(fresh.status()).as("%s", fresh.body()).isEqualTo(201);
    assertThat(late.status()).isEqualTo(412);
    assertThat(shown())
        .containsExactly("1 ZZM7 2026-07-01 to ", "1 ZZM0000001 2026-01-01 to 2026-06-30");
  }

  @Test
  void whatWasEnteredByMistakeMakesRoom() {
    Answer wrong = add(1, "2026-01-01", null);
    Map<String, Object> change =
        Map.of(
            "content", coverage(payer, 1, "ZZM0000001", "2026-01-01", null), "status", "INACTIVE");
    String address = ROOT + "coverages/" + wrong.id();

    assertThat(api.send("PUT", address, change, "If-Match", wrong.tag()).status()).isEqualTo(200);
    assertThat(add(1, "2026-01-01", null).status()).isEqualTo(201);
    Map<String, Object> back = new HashMap<>(change);
    back.put("status", "ACTIVE");
    Answer taken = api.send("PUT", address, back, "If-Match", "\"1\"");
    assertThat(taken.problem()).isEqualTo("coverage-overlaps");
    assertThat(pointers(taken)).containsExactly("#/content/order");
  }

  @Test
  void aSecondWithoutAFirstIsShownAndNotRefused() {
    add(2, "2026-01-01", null);
    assertThat(api.get(list).body().path("firstDayWithoutAnEarlierOne").asString())
        .isEqualTo("2026-01-01");

    add(1, "2026-01-01", null);
    assertThat(api.get(list).body().has("firstDayWithoutAnEarlierOne")).isFalse();
  }

  @Test
  void aChildOfTwoParentsGetsAHint() {
    api.post(list, child(1, "1980-10-01"));
    UUID march = api.post(list, child(2, "1990-03-05")).id();

    assertThat(api.get(list).body().path("firstByBirthday").asString()).isEqualTo(march.toString());
  }

  @Test
  void strangeCoveragesAreNamed() {
    Map<String, Object> wrong = coverage(UUID.randomUUID(), 4, "ZZM*1", "2026-02-01", "2026-01-01");
    wrong.put("relationship", "SPOUSE");
    Map<String, Object> both = coverage(payer, 1, "ZZM0000001", "2026-01-01", null);
    both.put("subscriber", PatientIT.details("Ann", "Demo", "1980-01-01"));

    assertThat(pointers(api.post(list, wrong)))
        .containsExactly("#/payerId", "#/order", "#/memberId", "#/lastDay", "#/subscriber");
    assertThat(pointers(api.post(list, both))).containsExactly("#/subscriber");
  }

  @Test
  void aChangeWithoutContentIsRefused() {
    Answer known = add(1, "2026-01-01", null);

    assertThat(
            pointers(
                api.send(
                    "PUT",
                    ROOT + "coverages/" + known.id(),
                    Map.of("status", "ACTIVE"),
                    "If-Match",
                    known.tag())))
        .containsExactly("#/content");
  }

  @Test
  void aBillerWritesCoverageAndNoPatient() {
    Api biller = api.as(office.with("BILLER").token());

    assertThat(biller.post(list, coverage(payer, 1, "ZZM0000001", "2026-01-01", null)).status())
        .isEqualTo(201);
    assertThat(biller.post(ROOT + "patients", Map.of()).status()).isEqualTo(403);
    assertThat(api.as(office.with("FINANCE_MANAGER").token()).get(list).status()).isEqualTo(403);
  }

  static Map<String, Object> coverage(
      UUID payer, int order, String member, String first, String last) {
    Map<String, Object> coverage =
        new HashMap<>(
            Map.of(
                "payerId", payer,
                "order", order,
                "relationship", "SELF",
                "memberId", member,
                "firstDay", first));
    if (last != null) {
      coverage.put("lastDay", last);
    }
    return coverage;
  }

  private Map<String, Object> child(int order, String birthOfParent) {
    Map<String, Object> coverage = coverage(payer, order, "ZZM" + order + "00", "2026-01-01", null);
    coverage.put("relationship", "CHILD");
    coverage.put("subscriber", PatientIT.details("Ann", "Demo", birthOfParent));
    return coverage;
  }

  private Answer add(int order, String first, String last) {
    return api.post(list, coverage(payer, order, "ZZM0000001", first, last));
  }

  private Answer replace(String address, String tag, Object wanted) {
    return api.send(
        "POST", address, wanted, "If-Match", tag, "Idempotency-Key", UUID.randomUUID().toString());
  }

  private List<String> shown() {
    return api.get(list)
        .body()
        .path("items")
        .valueStream()
        .map(item -> item.path("content"))
        .map(CoverageIT::text)
        .toList();
  }

  private static String text(JsonNode content) {
    return "%s %s %s to %s"
        .formatted(
            content.path("order").asString(),
            content.path("memberId").asString(),
            content.path("firstDay").asString(),
            content.path("lastDay").asString());
  }

  private static List<String> pointers(Answer refused) {
    assertThat(refused.status()).isEqualTo(422);
    return refused.body().path("errors").findValuesAsString("pointer");
  }
}
