package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class IdempotencyIT {

  private static final String PRACTICES = "/api/billing/v1/practices";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Office office;
  private Api api;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    api = new Api(port, office.with("TENANT_ADMIN").token());
  }

  @RepeatedTest(10)
  void sameKeyTwiceInParallelCreatesOne() {
    String key = UUID.randomUUID().toString();

    List<Answer> answers = Api.together(20, () -> add(key, "QFP"));

    assertThat(office.count("practice")).isEqualTo(1);
    assertThat(office.count("idempotency_key")).isEqualTo(1);
    assertThat(answers).extracting(Answer::status).contains(201).containsOnly(201, 409);
    assertThat(answers)
        .filteredOn(answer -> answer.status() == 409)
        .allSatisfy(answer -> assertThat(answer.problem()).isEqualTo("in-progress"));
    assertThat(answers)
        .filteredOn(answer -> answer.status() == 201)
        .extracting(Answer::id)
        .containsOnly(
            answers.stream()
                .filter(answer -> answer.status() == 201)
                .findFirst()
                .orElseThrow()
                .id());
  }

  @Test
  void sameKeyAndBodyGiveTheFirstAnswerAgain() {
    Answer first = add("k1", "QFP");
    Answer second = add("k1", "QFP");

    assertThat(first.status()).isEqualTo(201);
    assertThat(first.response().headers().firstValue("Idempotency-Replayed")).isEmpty();
    assertThat(second.status()).isEqualTo(201);
    assertThat(second.response().headers().firstValue("Idempotency-Replayed")).hasValue("true");
    assertThat(second.response().body()).isEqualTo(first.response().body());
    assertThat(second.tag()).isEqualTo(first.tag());
    assertThat(second.response().headers().firstValue("Content-Type"))
        .isEqualTo(first.response().headers().firstValue("Content-Type"));
    assertThat(office.count("practice")).isEqualTo(1);
  }

  @Test
  void sameKeyWithAnotherBodyIsRefused() {
    add("k1", "QFP");

    Answer second = add("k1", "MGO");

    assertThat(second.status()).isEqualTo(422);
    assertThat(second.problem()).isEqualTo("idempotency-key-reused");
    assertThat(office.count("practice")).isEqualTo(1);
  }

  @Test
  void refusedCallMayBeRepeatedWithTheSameKey() {
    assertThat(add("k1", "x").status()).isEqualTo(422);

    assertThat(add("k1", "QFP").status()).isEqualTo(201);
  }

  @Test
  void keyOfAnotherPersonIsFree() {
    add("k1", "QFP");
    Api colleague = api.as(office.worker(List.of("TENANT_ADMIN"), true).token());

    Answer answer = colleague.send("POST", PRACTICES, practice("MGO"), "Idempotency-Key", "k1");

    assertThat(answer.status()).isEqualTo(201);
    assertThat(office.count("practice")).isEqualTo(2);
  }

  @Test
  void missingOrLongKeyIsRefused() {
    Answer missing = api.send("POST", PRACTICES, practice("QFP"));
    Answer tooLong = add("k".repeat(65), "QFP");

    assertThat(missing.status()).isEqualTo(400);
    assertThat(missing.problem()).isEqualTo("idempotency-key-missing");
    assertThat(tooLong.status()).isEqualTo(400);
    assertThat(add("k".repeat(64), "QFP").status()).isEqualTo(201);
  }

  @Test
  void keyIsFreeAgainAfterItsEndAndOldOnesAreRemoved() {
    add("k1", "QFP");
    add("k2", "MGO");
    office.inside(
        () ->
            database
                .sql("update idempotency_key set expires_at = now() - interval '1 second'")
                .update());

    Answer again = add("k1", "LFP");

    assertThat(again.status()).isEqualTo(201);
    assertThat(again.response().headers().firstValue("Idempotency-Replayed")).isEmpty();
    assertThat(office.count("practice")).isEqualTo(3);
    assertThat(office.count("idempotency_key")).isEqualTo(1);
  }

  @Test
  void supportCannotReadTheRequests() {
    assertThat(
            database
                .sql(
                    """
                    select has_table_privilege('billing_support', 'practice', 'select')
                       and not has_table_privilege('billing_support', 'idempotency_key', 'select')
                    """)
                .query(Boolean.class)
                .single())
        .isTrue();
  }

  private Answer add(String key, String code) {
    return api.send("POST", PRACTICES, practice(code), "Idempotency-Key", key);
  }

  static Map<String, Object> practice(String code) {
    return new HashMap<>(
        Map.of(
            "code",
            code,
            "name",
            "Practice " + code,
            "npi",
            "9000000015",
            "timeZone",
            "America/Chicago"));
  }
}
