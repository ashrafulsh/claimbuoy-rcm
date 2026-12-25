package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.application.PriorAuths;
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

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class AuthUnitsIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private PriorAuths authorizations;

  private AuthOffice clinic;

  @BeforeEach
  void openAnOffice() {
    clinic = new AuthOffice(database, transactions, port, "NONE");
  }

  @Test
  void parallelFinaliseCannotOveruse() {
    UUID request = clinic.approved(1);

    var won = Api.together(10, () -> reserve(request, 1));

    assertThat(won).filteredOn(Boolean::booleanValue).hasSize(1);
    assertThat(clinic.row(request)).isEqualTo("USED_UP ZZA1 1 1");
  }

  @Test
  void unitsComeBackWhenTheVisitIsVoided() {
    UUID request = clinic.approved(3);

    assertThat(reserve(request, 2)).isTrue();
    assertThat(reserve(request, 2)).isFalse();
    assertThat(giveBack(request, 2)).isTrue();
    assertThat(giveBack(request, 1)).isFalse();
    assertThat(reserve(request, 3)).isTrue();
    assertThat(clinic.row(request)).isEqualTo("USED_UP ZZA1 3 3");
  }

  @Test
  void unitsThatCameBackToAUsedUpOneCanBeTakenAgain() {
    UUID request = clinic.approved(1);
    reserve(request, 1);

    assertThat(giveBack(request, 1)).isTrue();

    assertThat(reserve(request, 1)).isTrue();
  }

  @Test
  void nothingIsTakenOutsideTheDaysOrFromACancelledOne() {
    UUID request = clinic.approved(5);

    assertThat(
            clinic.office.inside(
                () -> authorizations.reserve(request, "ZZ301", 1, clinic.today.plusDays(91))))
        .isFalse();
    assertThat(
            clinic.office.inside(() -> authorizations.reserve(request, "ZZ302", 1, clinic.today)))
        .isFalse();
    clinic.change("update prior_auth set state = 'CANCELLED'");
    assertThat(reserve(request, 1)).isFalse();
  }

  private boolean reserve(UUID request, int units) {
    return clinic.office.inside(
        () -> authorizations.reserve(request, "ZZ301", units, clinic.today));
  }

  private boolean giveBack(UUID request, int units) {
    return clinic.office.inside(() -> authorizations.giveBack(request, "ZZ301", units));
  }
}
