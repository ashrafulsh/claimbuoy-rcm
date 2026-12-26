package io.claimbuoy.billing;

import static io.claimbuoy.billing.ClaimOffice.BATCHES;
import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.EventReader;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class BatchIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private List<EventReader> readers;

  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
  }

  @Test
  void aClaimIsQueuedOnceAndOneJobLeaves() {
    UUID claim = office.claim(line("ZZ101", 1));

    UUID batch = office.queued(claim);

    assertThat(office.state(claim)).isEqualTo("QUEUED");
    assertThat(office.submissions(claim)).containsExactly("1 1 QUEUED");
    assertThat(office.batch(batch)).isEqualTo("QUEUED 1 1 0 0");
    assertThat(office.jobs())
        .singleElement()
        .satisfies(
            job ->
                assertThat(job.path("payload").path("batchId").asString())
                    .isEqualTo(batch.toString()));
    assertThat(office.send(claim).problem()).isEqualTo("nothing-ready");
  }

  @Test
  void whatIsNotReadyIsLeftAndNamed() {
    UUID ready = office.claim(line("ZZ101", 1));
    UUID broken = office.claim(line("ZZ301", 1));

    Answer sent = office.send(ready, broken);

    assertThat(sent.status()).as("%s", sent.body()).isEqualTo(202);
    assertThat(sent.body().path("batches").path(0).path("claims").asInt()).isEqualTo(1);
    assertThat(sent.body().path("skipped").path(0).asString()).isEqualTo(broken.toString());
  }

  @Test
  void eachPayerGetsABatchOfItsOwn() {
    UUID first = office.claim(line("ZZ101", 1));
    UUID other =
        office.clinic.manager.post(AuthOffice.ROOT + "payers", PayerRuleIT.payer("ZZPAY09")).id();
    office.clinic.change(
        "update coverage set effective = daterange('2020-01-01', current_date - 5)");
    assertThat(
            office
                .clinic
                .desk
                .post(
                    AuthOffice.ROOT + "patients/" + office.clinic.patient + "/coverages",
                    CoverageIT.coverage(
                        other, 1, "ZZMOTHER", office.clinic.today.minusDays(4).toString(), null))
                .status())
        .isEqualTo(201);
    UUID second = office.claim(line("ZZ102", 1));

    Answer sent = office.send(first, second);

    assertThat(sent.status()).as("%s", sent.body()).isEqualTo(202);
    assertThat(sent.body().path("batches").findValuesAsString("claims")).containsExactly("1", "1");
    assertThat(sent.body().path("batches").findValuesAsString("payerId"))
        .doesNotHaveDuplicates()
        .contains(other.toString());
    assertThat(office.jobs()).hasSize(2);
  }

  @Test
  void allReadyTakesWhatIsReady() {
    UUID ready = office.claim(line("ZZ101", 1));
    office.claim(line("ZZ301", 1));

    Answer sent = office.biller.post(BATCHES, office.allReady());

    assertThat(sent.status()).as("%s", sent.body()).isEqualTo(202);
    assertThat(office.submissions(ready)).containsExactly("1 1 QUEUED");
    assertThat(sent.body().path("batches").path(0).path("claims").asInt()).isEqualTo(1);
  }

  @Test
  void aClientWithoutAddressOrTaxIdSendsNothing() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.clinic.change("update practice set address = null");

    Answer refused = office.send(claim);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("practice-incomplete");
    assertThat(office.state(claim)).isEqualTo("READY");
  }

  @Test
  void twoPeopleSameClaims() {
    office.claim(line("ZZ101", 1));
    UUID[] all = office.copies(99);
    assertThat(all).hasSize(100);

    List<Answer> answers = Api.together(2, () -> office.send(all));

    assertThat(office.clinic.office.count("claim_submission")).isEqualTo(100);
    assertThat(office.rows("select distinct state from claim")).containsExactly("QUEUED");
    int taken =
        answers.stream()
            .filter(one -> one.status() == 202)
            .mapToInt(one -> one.body().path("batches").path(0).path("claims").asInt())
            .sum();
    assertThat(taken).isEqualTo(100);
    assertThat(answers).extracting(Answer::status).contains(202).containsOnly(202, 409);
    assertThat(office.jobs())
        .hasSize((int) answers.stream().filter(one -> one.status() == 202).count());
  }

  @Test
  void whatWasSentNeverChanges() {
    office.queued(office.claim(line("ZZ101", 1)));

    for (String sql :
        List.of(
            "update claim_submission set state = 'ACCEPTED'",
            "update claim_submission set state = 'REJECTED'")) {
      assertThatThrownBy(() -> office.clinic.change(sql))
          .as(sql)
          .hasMessageContaining("never changes");
    }
    for (String sql :
        List.of(
            "update claim_submission set pcn = 'AAAAAAAAAAAAAAAAA'",
            "delete from claim_submission",
            "delete from claim_event",
            "update claim_event set kind = 'X'",
            "delete from deadline")) {
      assertThatThrownBy(() -> office.clinic.change(sql))
          .as(sql)
          .hasMessageContaining("permission denied");
    }
  }

  @Test
  void theContentIsSealed() {
    office.queued(office.claim(line("ZZ101", 1)));

    assertThat(
            office.scrub.ask(
                "select position('Testerson'::bytea in content_enc) from claim_submission",
                Integer.class))
        .isZero();
  }

  @Test
  void moreThanABatchHoldsIsRefused() {
    UUID[] many =
        IntStream.range(0, 5_001).mapToObj(number -> UUID.randomUUID()).toArray(UUID[]::new);

    assertThat(office.send(many).status()).isIn(400, 422);
    assertThat(
            office
                .biller
                .post(
                    BATCHES,
                    Map.of(
                        "practiceId",
                        office.clinic.practice,
                        "allReady",
                        true,
                        "claimIds",
                        List.of(many[0])))
                .status())
        .isEqualTo(422);
    assertThat(
            office
                .biller
                .post(BATCHES, Map.of("practiceId", office.clinic.practice, "claimIds", List.of()))
                .status())
        .isIn(400, 422);
  }
}
