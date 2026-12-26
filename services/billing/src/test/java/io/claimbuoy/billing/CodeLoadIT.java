package io.claimbuoy.billing;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.CodeSets;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class CodeLoadIT {

  private static final Logger LOG = LoggerFactory.getLogger(CodeLoadIT.class);
  private static final String SETS = "/api/billing/v1/code-sets";
  private static final String CODES = "/api/billing/v1/codes";
  private static final String PAIRS =
      "column_one,column_two,modifier_allowed,effective_from,effective_to\n";
  private static final String HEADER = "code,description,effective_from,effective_to\n";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private CodeSets sets;
  @Autowired private StringRedisTemplate redis;

  private Office office;
  private Api api;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    api = new Api(port, office.with("BILLING_MANAGER").token());
  }

  @Test
  void loadWithoutAttestationIsRefused() {
    Map<String, Object> wanted = set("PROCEDURE", "v1", "2026-01-01", null);
    wanted.put("licenceAttested", false);

    Answer refused = api.post(SETS, wanted);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.body().path("errors").findValuesAsString("pointer"))
        .containsExactly("#/licenceAttested");
    assertThat(office.count("code_set")).isZero();
  }

  @Test
  void badRowsAreListed() {
    String rows =
        IntStream.rangeClosed(1, 1000)
            .mapToObj(
                number ->
                    number % 400 == 0 || number == 7
                        ? "zz" + number + ",Demo,2026-01-01,\n"
                        : "ZZ" + number + ",Demo,2026-01-01,\n")
            .collect(Collectors.joining());
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);

    Answer loaded = load(id, HEADER + rows);

    assertThat(loaded.body().path("status").asString()).isEqualTo("REFUSED");
    assertThat(loaded.body().path("badRows").findValuesAsString("line"))
        .containsExactly("8", "401", "801");
    assertThat(office.count("code_entry")).isZero();
    assertThat(activate(id).status()).isEqualTo(409);
  }

  @Test
  void aStatusCategoryKeepsWhatItMeans() {
    UUID id = announce("CLAIM_STATUS_CATEGORY", "v1", "2026-01-01", null);

    Answer loaded =
        load(id, HEADER.replace("\n", ",role\n") + "ZZA3,Demo rejected,2026-01-01,,REJECTED\n");

    assertThat(loaded.body().path("status").asString()).isEqualTo("CHECKED");
    assertThat(
            office.inside(
                () ->
                    database
                        .sql("select attributes ->> 'role' from code_entry")
                        .query(String.class)
                        .list()))
        .containsExactly("REJECTED");
  }

  @Test
  void aCheckedListIsFoundAfterItWasSwitchedOn() {
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);
    Answer loaded =
        load(
            id,
            HEADER
                + "ZZ101,\"Demo visit, short\",2026-01-01,\n"
                + "ZZ102,Demo visit long,2026-01-01,2026-06-30\n"
                + "ZZ102,Demo visit longer,2026-07-01,\n"
                + "ZZ201,Demo injection,2026-01-01,\n");

    assertThat(loaded.body().path("status").asString()).isEqualTo("CHECKED");
    assertThat(loaded.body().path("rows").asInt()).isEqualTo(4);
    assertThat(found("ZZ1", "2026-08-01")).isEmpty();
    assertThat(activate(id).status()).isEqualTo(200);
    assertThat(found("zz1", "2026-08-01"))
        .containsExactly("Demo visit, short", "Demo visit longer");
    assertThat(found("injections", "2026-08-01")).containsExactly("Demo injection");
    assertThat(found("%25", "2026-08-01")).isEmpty();
    assertThat(found("ZZ1", "2025-08-01")).isEmpty();
    assertThat(description("ZZ102", "2026-06-30")).isEqualTo("Demo visit long");
    assertThat(description("ZZ102", "2026-07-01")).isEqualTo("Demo visit longer");
    assertThat(redis.keys("cb:" + office.tenant + ":code:*"))
        .containsExactly("cb:" + office.tenant + ":code:" + id + ":v1:ZZ102");
  }

  @Test
  void anotherTenantSeesNoCode() {
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);
    load(id, HEADER + "ZZ101,Demo,2026-01-01,\n");
    activate(id);
    Api stranger = api.as(new Office(database, transactions).with("BILLING_MANAGER").token());

    assertThat(stranger.get(SETS + "/" + id).status()).isEqualTo(404);
    assertThat(stranger.get(CODES + "/PROCEDURE/ZZ101?day=2026-08-01").status()).isEqualTo(404);
    assertThat(stranger.send("POST", SETS + "/" + id + "/file", HEADER).status()).isIn(404, 415);
  }

  @Test
  void theOldListStaysForOldDays() {
    UUID old = announce("PROCEDURE", "v1", "2026-01-01", null);
    UUID fresh = announce("PROCEDURE", "v2", "2026-07-01", null);
    UUID all = announce("PROCEDURE", "v3", "2026-01-01", null);
    UUID inside = announce("PROCEDURE", "v4", "2026-03-01", "2026-03-31");
    List.of(old, fresh, all, inside)
        .forEach(id -> load(id, HEADER + "ZZ101,List " + version(id) + ",2026-01-01,\n"));

    activate(old);
    activate(fresh);
    assertThat(description("ZZ101", "2026-06-30")).isEqualTo("List v1");
    assertThat(description("ZZ101", "2026-07-01")).isEqualTo("List v2");
    assertThat(activate(inside).problem()).isEqualTo("days-inside-another");

    activate(all);
    assertThat(description("ZZ101", "2026-06-30")).isEqualTo("List v3");
    assertThat(api.get(SETS + "/" + old).body().path("status").asString()).isEqualTo("RETIRED");
  }

  @Test
  void onlyOneOfManySwitchesWins() {
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);
    load(id, HEADER + "ZZ101,Demo,2026-01-01,\n");

    List<Answer> answers = Api.together(6, () -> activate(id));

    assertThat(answers).extracting(Answer::status).containsOnlyOnce(200).containsOnly(200, 409);
  }

  @Test
  void rowsThatShareADayAreRefused() {
    UUID codes = announce("PROCEDURE", "v1", "2026-01-01", null);
    UUID units = announce("UNIT_EDIT", "v1", "2026-01-01", null);
    UUID pairs = announce("PAIR_EDIT", "v1", "2026-01-01", null);

    Answer same = load(codes, HEADER + "ZZ101,A,2026-01-01,\nZZ101,B,2026-01-01,\n");
    Answer overlap = load(codes, HEADER + "ZZ101,A,2026-01-01,\nZZ101,B,2026-05-01,\n");
    Answer twice = load(units, "code,max_units,basis\nZZ101,2,DAY\nZZ101,3,LINE\n");
    Answer pair =
        load(
            pairs,
            "column_one,column_two,modifier_allowed,effective_from,effective_to\n"
                + "ZZ101,ZZ201,1,2026-01-01,2026-02-01\nZZ101,ZZ201,0,2026-02-01,\n");

    assertThat(same.body().path("badRows").findValuesAsString("line")).containsExactly("3");
    assertThat(overlap.body().path("badRows").findValuesAsString("detail"))
        .containsExactly("ZZ101 is valid twice from 2026-05-01");
    assertThat(twice.body().path("badRows").findValuesAsString("line")).containsExactly("3");
    assertThat(pair.body().path("badRows").findValuesAsString("detail"))
        .containsExactly("ZZ101 with ZZ201 is valid twice from 2026-02-01");
  }

  @Test
  void aLoadThatBreaksOffCanBeRepeated() {
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);
    InputStream broken =
        new InputStream() {
          private final InputStream begin = text(HEADER + "ZZ101,Demo,2026-01-01,\n");

          @Override
          public int read() throws IOException {
            int next = begin.read();
            if (next < 0) {
              throw new IOException("the line was cut");
            }
            return next;
          }
        };

    assertThatThrownBy(
            () ->
                TenantContext.run(
                    TenantScope.wholeTenant(office.tenant), () -> sets.load(id, broken)))
        .hasRootCauseMessage("the line was cut");

    assertThat(api.get(SETS + "/" + id).body().path("status").asString()).isEqualTo("UPLOADED");
    assertThat(load(id, HEADER + "ZZ101,Demo,2026-01-01,\n").body().path("status").asString())
        .isEqualTo("CHECKED");
  }

  @Test
  void whatABrokenLoadLeftIsRemovedAfterADay() {
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);
    String rows =
        IntStream.rangeClosed(1, 20_001)
            .mapToObj("ZZ%05d,Demo,2026-01-01,\n"::formatted)
            .collect(Collectors.joining());
    InputStream broken =
        new SequenceInputStream(
            text(HEADER + rows),
            new InputStream() {
              @Override
              public int read() throws IOException {
                throw new IOException("the line was cut");
              }
            });
    TenantScope scope = TenantScope.wholeTenant(office.tenant);

    assertThatThrownBy(() -> TenantContext.run(scope, () -> sets.load(id, broken)))
        .hasRootCauseMessage("the line was cut");
    assertThat(office.count("code_entry")).isEqualTo(20_000);
    TenantContext.run(scope, sets::removeAbandonedLoads);
    assertThat(office.count("code_entry")).isEqualTo(20_000);
    office.inside(
        () ->
            database
                .sql("update code_set set loading_since = loading_since - interval '2 days'")
                .update());
    TenantContext.run(scope, sets::removeAbandonedLoads);

    assertThat(office.count("code_entry")).isZero();
  }

  @Test
  void aListThatIsLoadedAgainCannotBeSwitchedOn() {
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);
    load(id, HEADER + "ZZ101,Demo,2026-01-01,\n");
    CompletableFuture<Answer> activated = new CompletableFuture<>();

    office.inside(
        () -> {
          database
              .sql("update code_set set status = 'UPLOADED' where id = :id")
              .param("id", id)
              .update();
          activated.completeAsync(() -> activate(id));
          await()
              .until(
                  () ->
                      database
                          .sql("select count(*) from pg_locks where not granted")
                          .query(Long.class)
                          .single(),
                  waiting -> waiting > 0);
          return null;
        });

    assertThat(activated.join().status()).isEqualTo(409);
  }

  @Test
  void anEmptyFileIsRefusedLikeAnyOther() {
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);

    Answer loaded = load(id, "");

    assertThat(loaded.body().path("status").asString()).isEqualTo("REFUSED");
    assertThat(loaded.body().path("badRows").findValuesAsString("line")).containsExactly("1");
  }

  @Test
  void aLargeFileThatIsRefusedEarlyStillGetsItsAnswer() {
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);

    Answer loaded = load(id, "code,text\n" + "ZZ101,Demo\n".repeat(2_000_000));

    assertThat(loaded.body().path("status").asString()).isEqualTo("REFUSED");
    assertThat(loaded.body().path("badRows").findValuesAsString("line")).containsExactly("1");
  }

  @Test
  void rowsOfAnAbandonedLoadAreRemoved() {
    UUID id = announce("PROCEDURE", "v1", "2026-01-01", null);
    UUID pairs = announce("PAIR_EDIT", "v1", "2026-01-01", null);
    office.inside(
        () ->
            database
                .sql(
                    """
                    with load as (
                      update code_set
                         set loading = gen_random_uuid(), loading_since = now() - interval '2 days'
                       where id in (:id, :pairs)),
                    pair as (
                      insert into code_pair_edit
                        (tenant_id, code_set_id, column_one, column_two, modifier_allowed, effective)
                      values (:tenant, :pairs, 'ZZ101', 'ZZ102', true, '[2026-01-01,)'))
                    insert into code_entry (tenant_id, code_set_id, code, description, effective)
                    values (:tenant, :id, 'ZZ101', 'Demo', '[2026-01-01,)')
                    """)
                .param("id", id)
                .param("pairs", pairs)
                .param("tenant", office.tenant)
                .update());

    TenantContext.run(TenantScope.wholeTenant(office.tenant), sets::removeAbandonedLoads);

    assertThat(office.count("code_entry")).isZero();
    assertThat(office.count("code_pair_edit")).isZero();
  }

  @Test
  @EnabledIfSystemProperty(named = "nightly", matches = "true")
  void millionsOfPairs() {
    UUID id = announce("PAIR_EDIT", "v1", "2026-01-01", null);
    int rows = 2_600_000;
    long begun = System.nanoTime();

    TenantContext.run(TenantScope.wholeTenant(office.tenant), () -> sets.load(id, new Pairs(rows)));

    long seconds = (System.nanoTime() - begun) / 1_000_000_000;
    Runtime memory = Runtime.getRuntime();
    LOG.info(
        "loaded {} pairs in {} s with {} MiB of heap in use",
        rows,
        seconds,
        (memory.totalMemory() - memory.freeMemory()) >> 20);
    assertThat(api.get(SETS + "/" + id).body().path("rows").asInt()).isEqualTo(rows);
    assertThat(seconds).isLessThan(90);

    assertThat(load(id, PAIRS + "ZZ101,ZZ102,1,2026-01-01,\n").body().path("rows").asInt())
        .isEqualTo(1);
    assertThat(office.count("code_pair_edit")).isEqualTo(1);
  }

  private static final class Pairs extends InputStream {
    private final int rows;
    private int row;
    private InputStream part =
        text("column_one,column_two,modifier_allowed,effective_from,effective_to\n");

    private Pairs(int rows) {
      this.rows = rows;
    }

    @Override
    public int read() throws IOException {
      byte[] one = new byte[1];
      return read(one, 0, 1) < 0 ? -1 : one[0];
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
      int read = part.read(target, offset, length);
      if (read >= 0 || row == rows) {
        return read;
      }
      StringBuilder next = new StringBuilder();
      for (int end = Math.min(rows, row + 1000); row < end; row++) {
        next.append("ZZ%05d,ZZ%05d,1,2026-01-01,\n".formatted(row / 1000, row % 1000));
      }
      part = text(next.toString());
      return part.read(target, offset, length);
    }
  }

  private UUID announce(String kind, String version, String first, String last) {
    Answer added = api.post(SETS, set(kind, version, first, last));
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    return added.id();
  }

  private String version(UUID id) {
    return api.get(SETS + "/" + id).body().path("version").asString();
  }

  private Answer load(UUID id, String content) {
    Answer loaded = api.upload(SETS + "/" + id + "/file", content);
    assertThat(loaded.status()).as("%s", loaded.body()).isEqualTo(200);
    return loaded;
  }

  private Answer activate(UUID id) {
    return api.post(SETS + "/" + id + "/activate", "");
  }

  private List<String> found(String text, String day) {
    return api.get(CODES + "?kind=PROCEDURE&q=" + text + "&day=" + day)
        .body()
        .path("items")
        .findValuesAsString("description");
  }

  private String description(String code, String day) {
    return api.get(CODES + "/PROCEDURE/" + code + "?day=" + day)
        .body()
        .path("description")
        .asString();
  }

  private static InputStream text(String content) {
    return new ByteArrayInputStream(content.getBytes(UTF_8));
  }

  private static Map<String, Object> set(String kind, String version, String first, String last) {
    Map<String, Object> wanted =
        new HashMap<>(
            Map.of(
                "kind",
                kind,
                "name",
                "Demo list",
                "version",
                version,
                "firstDay",
                first,
                "source",
                "Invented for tests",
                "licenceAttested",
                true,
                "attestedBy",
                "Test Person"));
    if (last != null) {
      wanted.put("lastDay", last);
    }
    return wanted;
  }
}
