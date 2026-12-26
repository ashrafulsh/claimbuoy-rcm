package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.SETS;
import static io.claimbuoy.billing.ScrubOffice.codes;
import static io.claimbuoy.billing.ScrubOffice.line;
import static io.claimbuoy.billing.ScrubOffice.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.testkit.EventContract;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class RuleSetIT {

  private static final Object EVERY = Map.of("exists", "encounter.date");

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private StringRedisTemplate redis;

  private ScrubOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ScrubOffice(database, transactions, port, rules);
  }

  @Test
  void aNewOfficeHasTheBaseRules() {
    JsonNode first = office.newestSet();

    assertThat(first.path("state").asString()).isEqualTo("PUBLISHED");
    assertThat(first.path("ruleCount").asInt()).isEqualTo(13);
    assertThat(Api.together(4, () -> office.newestSet().path("id").asString()))
        .containsOnly(first.path("id").asString());
  }

  @Test
  void aDraftIsWrittenTestedAndPutInUse() {
    UUID visit = office.finished(line("ZZ101", 1));
    office.finished(line("ZZ102", 1));
    UUID set = office.draft();
    Answer added =
        office.addRule(
            set,
            rule(
                "OWN-001",
                Map.of("forEach", "lines", "where", Map.of("eq", List.of("line.code", "ZZ101")))));
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);

    assertThat(office.publish(set, Map.of()).problem()).isEqualTo("test-run-needed");
    office.tested(set);
    JsonNode result = office.manager.get(SETS + "/" + set + "/test-run").body();
    assertThat(result.path("state").asString()).isEqualTo("DONE");
    assertThat(result.path("visits").asInt()).isEqualTo(2);
    JsonNode own = result.path("results").path(0);
    assertThat(own.path("code").asString()).isEqualTo("OWN-001");
    assertThat(own.path("added").asInt()).isEqualTo(1);
    assertThat(own.path("addedVisits").path(0).path("encounterId").asString())
        .isEqualTo(visit.toString());

    assertThat(office.publish(set, Map.of()).problem()).isEqualTo("fires-often");
    Answer done = office.publish(set, Map.of("oftenAccepted", true, "note", "Own rule"));
    assertThat(done.status()).as("%s", done.body()).isEqualTo(200);
    assertThat(done.body().path("head").path("number").asInt()).isEqualTo(2);

    JsonNode run = office.checked(visit);
    assertThat(run.path("setNumber").asInt()).isEqualTo(2);
    assertThat(codes(run)).containsExactly("OWN-001");
    assertThat(redis.keys("cb:" + office.clinic.office.tenant + ":rules:*"))
        .contains("cb:" + office.clinic.office.tenant + ":rules:2");
    assertThat(
            office.ask(
                "select string_agg(set_number::text, ',' order by id) from scrub_run where"
                    + " encounter_id = '"
                    + visit
                    + "'",
                String.class))
        .isEqualTo("1,2");
  }

  @Test
  void publishWithoutTestRunRefused() {
    office.finished(line("ZZ101", 1));
    UUID set = office.draft();
    office.tested(set);
    assertThat(office.addRule(set, rule("OWN-001", Map.of("missing", "encounter.date"))).status())
        .isEqualTo(201);

    assertThat(office.publish(set, Map.of()).problem()).isEqualTo("test-run-needed");
    office.tested(set);
    assertThat(office.publish(set, Map.of()).status()).isEqualTo(200);
  }

  @Test
  void publishedIsImmutable() {
    String published = SETS + "/" + office.newestSet().path("id").asString();
    JsonNode rule = office.manager.get(published).body().path("rules").path(0);

    assertThat(
            office
                .manager
                .send(
                    "PUT",
                    published + "/rules/" + rule.path("id").asString(),
                    rule.path("rule"),
                    "If-Match",
                    office.manager.get(published).tag())
                .problem())
        .isEqualTo("not-a-draft");
    for (String sql :
        List.of(
            "update scrub_rule set message = 'x'",
            "delete from scrub_rule",
            "insert into scrub_rule (tenant_id, rule_set_id, code, name, severity, scope, condition,"
                + " message, fix_text, target) select tenant_id, id, 'OWN-001', 'x', 'ERROR', '{}',"
                + " '{}', 'x', 'x', 'LINE' from scrub_rule_set",
            "update scrub_rule_set set state = 'DRAFT', published_at = null, effective_from = null",
            "update scrub_rule_set set effective_from = '2030-01-01'")) {
      assertThatThrownBy(() -> office.clinic.change(sql))
          .as(sql)
          .hasMessageContaining("never change");
    }
  }

  @Test
  void aSetForTomorrowWaits() {
    UUID set = office.draft();
    office.addRule(set, rule("OWN-001", EVERY));
    office.tested(set);
    assertThat(
            office
                .publish(set, Map.of("effectiveFrom", office.clinic.today.minusDays(1).toString()))
                .status())
        .isEqualTo(422);
    assertThat(
            office
                .publish(set, Map.of("effectiveFrom", office.clinic.today.plusDays(1).toString()))
                .status())
        .isEqualTo(200);

    assertThat(office.checked(office.opened(line("ZZ101", 1))).path("setNumber").asInt())
        .isEqualTo(1);
    assertThat(
            office.ask(
                "select string_agg(state, ',' order by number) from scrub_rule_set", String.class))
        .isEqualTo("PUBLISHED,PUBLISHED");
  }

  @Test
  void twoWhoPublishAtOnceMakeOneSet() {
    UUID set = office.draft();
    office.tested(set);
    String tag = office.set(set).tag();

    List<Integer> answers =
        Api.together(
            4,
            () ->
                office
                    .manager
                    .send("POST", SETS + "/" + set + "/publish", Map.of(), "If-Match", tag)
                    .status());

    assertThat(answers).containsExactlyInAnyOrder(200, 412, 412, 412);
    assertThat(
            office.ask(
                "select string_agg(state, ',' order by number) from scrub_rule_set", String.class))
        .isEqualTo("PUBLISHED,PUBLISHED");
  }

  @Test
  void aChangeDuringPublishingIsEitherTestedOrRefused() {
    for (int round = 0; round < 5; round++) {
      UUID set = office.draft();
      JsonNode kept = office.set(set).body().path("rules").path(0);
      office.tested(set);
      String tag = office.set(set).tag();
      String address = SETS + "/" + set;
      AtomicInteger turn = new AtomicInteger();

      List<Integer> answers =
          Api.together(
              2,
              () ->
                  turn.getAndIncrement() == 0
                      ? office
                          .manager
                          .send("POST", address + "/publish", Map.of(), "If-Match", tag)
                          .status()
                      : office
                          .manager
                          .send(
                              "DELETE",
                              address + "/rules/" + kept.path("id").asString(),
                              "",
                              "If-Match",
                              tag)
                          .status());

      assertThat(answers).containsExactlyInAnyOrder(200, 412);
      if (office.set(set).body().path("head").path("state").asString().equals("DRAFT")) {
        office.tested(set);
        assertThat(office.publish(set, Map.of()).status()).isEqualTo(200);
      } else {
        assertThat(office.set(set).body().path("rules").valueStream().map(JsonNode::toString))
            .contains(kept.toString());
      }
    }
  }

  @Test
  void checksDuringPublishingUseOneWholeSet() {
    List<UUID> visits =
        IntStream.range(0, 8).mapToObj(at -> office.opened(line("ZZ101", at + 1))).toList();
    UUID set = office.draft();
    office.addRule(set, rule("OWN-001", EVERY));
    office.tested(set);
    AtomicInteger turn = new AtomicInteger();

    Api.together(
        9,
        () -> {
          int at = turn.getAndIncrement();
          return at == 4
              ? office.publish(set, Map.of("oftenAccepted", true)).status()
              : office.checked(visits.get(at % 8)).path("setNumber").asInt();
        });

    assertThat(
            office.ask(
                "select count(*) from scrub_run run where (set_number = 2) <> exists (select from"
                    + " scrub_finding found where found.scrub_run_id = run.id"
                    + " and found.code = 'OWN-001')",
                Long.class))
        .isZero();
    assertThat(office.checked(visits.getFirst()).path("setNumber").asInt()).isEqualTo(2);
  }

  @Test
  void theTrailShowsAChangeBehindALongList() {
    UUID set = office.draft();
    Map<String, Object> wanted = rule("OWN-001", EVERY);
    wanted.put("payers", IntStream.range(0, 90).mapToObj(at -> "ZZPAY" + (100 + at)).toList());
    office.addRule(set, wanted);
    JsonNode own =
        office
            .set(set)
            .body()
            .path("rules")
            .valueStream()
            .filter(one -> one.path("rule").path("code").asString().equals("OWN-001"))
            .findFirst()
            .orElseThrow();
    wanted.put("fix", "Do something else");
    Answer changed =
        office.manager.send(
            "PUT",
            SETS + "/" + set + "/rules/" + own.path("id").asString(),
            wanted,
            "If-Match",
            office.set(set).tag());
    assertThat(changed.status()).as("%s", changed.body()).isEqualTo(200);

    assertThat(
            office.ask(
                "select count(*) from audit_log where action = 'RULE_SET_CHANGED'"
                    + " and detail #>> '{rule,old}' <> detail #>> '{rule,new}'",
                Long.class))
        .isEqualTo(1);
  }

  @Test
  void aWrongRuleIsRefusedWithItsPlace() {
    UUID set = office.draft();
    Map<String, Object> wrong = rule("AUTH-001", Map.of("eq", List.of("line.colour", "red")));
    wrong.put("message", "<b>{line.no}</b>");

    Answer refused = office.addRule(set, wrong);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(
            refused.body().path("errors").valueStream().map(one -> one.path("pointer").asString()))
        .containsExactlyInAnyOrder("#/condition/eq/0", "#/code");
    Map<String, Object> huge = new HashMap<>(rule("OWN-001", EVERY));
    huge.put("condition", Map.of("eq", List.of("payer.id", "Z".repeat(5_000_000))));
    assertThat(office.addRule(set, huge).status()).isIn(413, 422);
    assertThat(office.manager.post(SETS, Map.of("fromId", set.toString())).problem())
        .isEqualTo("draft-there");
  }

  @Test
  void aSetWithoutRulesIsNotPutInUse() {
    UUID set = office.draft();
    office.clinic.change("delete from scrub_rule where rule_set_id = '" + set + "'");
    office.tested(set);

    assertThat(office.publish(set, Map.of()).problem()).isEqualTo("no-rules");
  }

  @Test
  void theJobOfATestKeepsItsForm() {
    UUID set = office.draft();
    office.tested(set);

    String job =
        office.ask(
            "select payload::text from outbox where destination = 'cb.billing.test-rules'",
            String.class);
    assertThat(EventContract.faults("cb.billing.test-rules", job)).isEmpty();
  }
}
