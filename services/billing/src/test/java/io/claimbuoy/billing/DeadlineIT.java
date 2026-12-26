package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.EventReader;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class DeadlineIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private List<EventReader> readers;

  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
    office.listStatuses();
  }

  @Test
  void notMetBySending() {
    UUID claim = sent();
    office.accepted(office.newest(claim));

    assertThat(deadlines(claim)).containsExactly("FILING_ORIGINAL OPEN");
  }

  @ParameterizedTest
  @ValueSource(strings = {"OPEN", "MISSED"})
  void metByPayerAccept(String before) {
    UUID claim = sent();
    office.clinic.change("update deadline set state = '" + before + "'");

    office.tell(
        office.answer(
            office.newest(claim),
            Map.of("payerClaimNumber", "ZZPCN1", "date", office.clinic.today.toString()),
            ClaimOffice.status("ZZA2", "ZZS02", "")));

    assertThat(deadlines(claim)).containsExactly("FILING_ORIGINAL MET " + office.clinic.today);
  }

  @Test
  void aDayFromLastYearIsNotBelieved() {
    UUID claim = sent();

    office.tell(
        office.answer(
            office.newest(claim),
            Map.of(
                "payerClaimNumber", "ZZPCN1", "date", office.clinic.today.minusYears(1).toString()),
            ClaimOffice.status("ZZA2", "ZZS02", "")));

    assertThat(deadlines(claim)).containsExactly("FILING_ORIGINAL MET " + office.clinic.today);
  }

  @Test
  void aRejectLeavesItOpen() {
    UUID claim = sent();

    office.rejected(office.newest(claim));

    assertThat(deadlines(claim)).containsExactly("FILING_ORIGINAL OPEN");
  }

  @Test
  void aCorrectionMeetsItsOwn() {
    UUID claim = office.decided("ADJUDICATED_PAID");
    office.clinic.change(
        """
        insert into deadline (tenant_id, practice_id, kind, claim_id, due_on, basis)
        select tenant_id, practice_id, 'FILING_CORRECTED', claim_id, due_on, basis from deadline
        """);
    office.again(claim, "correct", Map.of("reason", "Billed twice"));

    office.acceptedByPayer(office.newest(claim), "ZZPCN2");

    assertThat(deadlines(claim))
        .containsExactly("FILING_CORRECTED MET " + office.clinic.today, "FILING_ORIGINAL OPEN");
    assertThat(office.view(claim).path("payerClaimNumber").asString()).isEqualTo("ZZPCN2");
  }

  private UUID sent() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.tell("BatchSent", office.queued(claim), Map.of());
    return claim;
  }

  private List<String> deadlines(UUID claim) {
    return office.rows(
        "select concat_ws(' ', kind, state, met_on) from deadline where claim_id = '%s' order by 1"
            .formatted(claim));
  }
}
