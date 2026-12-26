package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.billing.application.EncounterStore;
import io.claimbuoy.billing.domain.AuthTaking;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class AuthUnitsIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private EncounterStore encounters;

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

    assertThat(clinic.row(request)).isEqualTo("USED_UP ZZA1 1 1");
    assertThat(giveBack(request, 1)).isTrue();

    assertThat(clinic.row(request)).isEqualTo("APPROVED ZZA1 1 0");
    assertThat(reserve(request, 1)).isTrue();
  }

  @Test
  void aPartForFewerDaysIsStillAPartWhenItsUnitsComeBack() {
    UUID request = clinic.written(2);
    var part = clinic.decision("PARTIAL", "ZZA1", 2);
    var line = clinic.line("ZZ301", 2);
    line.put("lastDay", clinic.today.plusDays(27).toString());
    part.put("lines", List.of(line));
    assertThat(clinic.record(request, part).status()).isEqualTo(200);
    assertThat(clinic.row(request)).isEqualTo("PARTIAL ZZA1 2 0");
    reserve(request, 2);

    assertThat(giveBack(request, 1)).isTrue();

    assertThat(clinic.row(request)).isEqualTo("PARTIAL ZZA1 2 1");
  }

  @Test
  void theLastUnitsOfTwoCodesTakenAtOnceUseItUp() {
    UUID request = clinic.approved(1);
    clinic.change(
        "insert into prior_auth_line (prior_auth_id, tenant_id, practice_id, code, requested_units,"
            + " wanted, approved_units, valid) select prior_auth_id, tenant_id, practice_id, 'ZZ302',"
            + " 1, wanted, 1, valid from prior_auth_line where prior_auth_id = '"
            + request
            + "'");
    AtomicInteger place = new AtomicInteger();

    var won =
        Api.together(
            2,
            () ->
                clinic.office.inside(
                    () -> reserve("ZZ30" + place.incrementAndGet(), 1, clinic.today)));

    assertThat(won).containsExactly(true, true);
    assertThat(clinic.row(request)).isEqualTo("USED_UP ZZA1 1 1");
  }

  @Test
  void lessThanOneUnitIsNotTaken() {
    UUID request = clinic.approved(1);

    assertThatThrownBy(() -> reserve(request, -1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> giveBack(request, 0)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void nothingIsTakenOutsideTheDaysOrFromACancelledOne() {
    UUID request = clinic.approved(5);

    assertThat(clinic.office.inside(() -> reserve("ZZ301", 1, clinic.today.plusDays(91))))
        .isFalse();
    assertThat(clinic.office.inside(() -> reserve("ZZ302", 1, clinic.today))).isFalse();
    clinic.change("update prior_auth set state = 'CANCELLED'");
    assertThat(reserve(request, 1)).isFalse();
  }

  private boolean reserve(UUID request, int units) {
    return clinic.office.inside(() -> reserve("ZZ301", units, clinic.today));
  }

  private boolean reserve(String code, int units, LocalDate day) {
    AuthTaking taking =
        AuthTaking.of(
            day,
            List.of(new AuthTaking.Wanted(code, units)),
            encounters.holdAuthorizations(clinic.coverage, Set.of(code), day));
    encounters.take(taking.units());
    return !taking.units().isEmpty();
  }

  private boolean giveBack(UUID request, int units) {
    UUID line =
        clinic.office.inside(
            () ->
                database
                    .sql(
                        "select id from prior_auth_line where prior_auth_id = :id and code = 'ZZ301'")
                    .param("id", request)
                    .query(UUID.class)
                    .single());
    AuthTaking given = new AuthTaking(List.of(line), Map.of(line, units));
    try {
      clinic.office.inside(
          () -> {
            encounters.giveBack(given.units());
            return true;
          });
      return true;
    } catch (DataIntegrityViolationException moreThanTaken) {
      return false;
    }
  }
}
