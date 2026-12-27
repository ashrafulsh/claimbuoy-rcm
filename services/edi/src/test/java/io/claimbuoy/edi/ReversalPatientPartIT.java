package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.RemitLine.Clinic;
import io.claimbuoy.testkit.RoundTrips;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import({Desk.class, RemitLine.class, RemitLine.Breaker.class, RoundTrips.class})
class ReversalPatientPartIT {

  private static final String[] BACK = RemitFile.entries("WO:ZZ1*-80");

  @Autowired private RemitLine line;

  private Clinic clinic;

  @BeforeEach
  void open() {
    clinic = line.open();
  }

  private void original(String[] claim, String paid) {
    line.read(clinic, RemitFile.of(7, paid, claim));
  }

  private void reversed(String[] claim, String... changes) {
    line.read(
        clinic,
        RemitFile.file().trace("ZZEFT2").pays("0", RemitFile.changed(claim, changes), BACK).at(8));
  }

  private boolean held() {
    return (boolean)
        line.rows(clinic, "select held from remit_claim where status_code = '22'")
            .getFirst()
            .get("held");
  }

  @Test
  void theMissingPartIsFoundInTheStoredOriginal() {
    original(RemitFile.SIMPLE, "80");

    reversed(RemitFile.REVERSAL_WITHOUT_PATIENT);

    assertThat(held()).isFalse();
    assertThat(line.issues(clinic)).containsExactly("CLAIM REVERSAL_PR_OMITTED");
    assertThat(line.states(clinic)).containsExactly("RELEASED", "RELEASED");
    assertThat(line.remittance(clinic)).containsEntry("held_count", 0);
  }

  @Test
  void theOriginalMayBeInTheSameFile() {
    line.read(clinic, RemitFile.of(7, "0", RemitFile.SIMPLE, RemitFile.REVERSAL_WITHOUT_PATIENT));

    assertThat(held()).isFalse();
    assertThat(line.issues(clinic)).containsExactly("CLAIM REVERSAL_PR_OMITTED");
  }

  @Test
  void anOriginalThatComesLaterDoesNotCount() {
    line.read(clinic, RemitFile.of(7, "0", RemitFile.REVERSAL_WITHOUT_PATIENT, RemitFile.SIMPLE));

    assertThat(held()).isTrue();
  }

  @Test
  void withoutTheOriginalItIsHeld() {
    reversed(RemitFile.REVERSAL_WITHOUT_PATIENT);

    assertThat(held()).isTrue();
    assertThat(line.issues(clinic))
        .containsExactly(
            "LINE 1 LINE_UNBALANCED -10000 -8000", "CLAIM CLAIM_UNBALANCED -10000 -8000");
  }

  @Test
  void anotherPayersClaimIsNoOriginal() {
    original(RemitFile.SIMPLE, "80");
    Clinic other = line.open();
    line.read(other, RemitFile.file().pays("0", RemitFile.REVERSAL_WITHOUT_PATIENT, BACK).at(8));

    assertThat(line.issues(other)).hasSize(2);
  }

  @Test
  void theNumberOfThePayerMayBeAnother() {
    original(RemitFile.SIMPLE, "80");

    reversed(RemitFile.REVERSAL_WITHOUT_PATIENT, "ZZICN1", "ZZICN7");

    assertThat(held()).isFalse();
  }

  @Test
  void oneCentLessIsHeld() {
    original(RemitFile.SIMPLE, "80");

    line.read(
        clinic,
        RemitFile.file()
            .trace("ZZEFT2")
            .pays(
                "0",
                RemitFile.changed(RemitFile.REVERSAL_WITHOUT_PATIENT, "*-80", "*-79.99"),
                RemitFile.entries("WO:ZZ1*-79.99"))
            .at(8));

    assertThat(held()).isTrue();
  }

  @Test
  void theGapMustBeOnTheRightLine() {
    original(RemitFile.TWO_LINES, "140");
    String[] wrong = {
      "CLP*PCN2*22*-240*-140**12*ZZICN2",
      "SVC*HC:ZZ101*-150*-100**-1",
      "CAS*CO*ZZ001*-50",
      "SVC*HC:ZZ102*-90*-40**-1",
      "CAS*CO*ZZ001*-30"
    };

    line.read(
        clinic,
        RemitFile.file().trace("ZZEFT2").pays("0", wrong, RemitFile.entries("WO:ZZ1*-140")).at(8));

    assertThat(held()).isTrue();
  }

  @Test
  void aDiscardedOriginalDoesNotCount() {
    original(RemitFile.SIMPLE, "81");
    UUID id = (UUID) line.remittance(clinic).get("id");
    assertThat(line.press(clinic, id, "discard").statusCode()).isEqualTo(200);

    reversed(RemitFile.REVERSAL_WITHOUT_PATIENT);

    assertThat(held()).isTrue();
  }
}
