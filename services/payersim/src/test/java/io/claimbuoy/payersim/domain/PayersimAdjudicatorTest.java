package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PayersimAdjudicatorTest {

  private static final PriceBook PRICES =
      PriceBook.of(
          """
          npi,payer,code,modifier,method,amount,percent,capped,steps
          9000000015,ZZPAY01,ZZ101,,FEE,100.00,100,yes,
          9000000015,ZZPAY01,ZZ101,Z1,FEE,85.00,100,yes,
          9000000015,ZZPAY01,ZZ102,,FEE,60.00,100,yes,
          9000000015,ZZPAY01,ZZ103,,FEE,33.33,110,yes,
          9000000015,ZZPAY01,ZZ201,,FEE,100.00,110,yes,100|50
          9000000015,ZZPAY01,ZZ202,,FEE,90.00,100,yes,100|50
          9000000015,ZZPAY01,ZZ204,,FLAT,72.50,,no,
          9000000015,ZZPAY01,*,,CHARGE,,62.5,no,
          """);

  private static String bill(String ending, String... lines) {
    StringBuilder text =
        new StringBuilder(
            "ISA*00*          *00*          *ZZ*CLAIMBUOY      *ZZ*PAYERSIM       "
                + "*261225*1015*^*00501*000000007*0*T*:~\n");
    text.append("HL*1**20*1~NM1*85*2*DEMO PRACTICE*****XX*9000000015~");
    text.append("HL*2*1*22*0~SBR*P*18*******CI~");
    text.append("NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM00000%s~".formatted(ending));
    text.append("NM1*PR*2*DEMO PAYER*****PI*ZZPAY01~CLM*PCN1*0***11:B:1*Y*A*Y*Y~");
    for (int at = 0; at < lines.length; at++) {
      String[] parts = lines[at].split(" ");
      text.append(
          "LX*%1$d~SV1*HC:%2$s*%3$s*UN*%4$s***1~DTP*472*D8*20261201~REF*6R*L%1$d~"
              .formatted(at + 1, parts[0], parts[1], parts[2]));
    }
    return text.append("SE*1*0001~").toString();
  }

  private static Decision decided(String ending, String... lines) {
    Bill bill = Bill.read(bill(ending, lines).getBytes(US_ASCII)).getFirst();
    return Decision.on(bill, PRICES.allowed(bill));
  }

  private static List<String> shown(Decision decision) {
    return decision.lines().stream()
        .map(
            line ->
                line.paidCents()
                    + line.adjustments().stream()
                        .map(one -> " " + one.group() + one.reason() + "=" + one.cents())
                        .reduce("", String::concat))
        .toList();
  }

  @Test
  void paysASimpleClaimPerContract() {
    Decision paid = decided("01", "ZZ101 150 1");

    assertThat(shown(paid)).containsExactly("8000 COZZ001=5000 PRZZ003=2000");
    assertThat(paid.status()).isEqualTo("1");
  }

  @Test
  void takesTheDeductibleOnce() {
    Decision paid = decided("02", "ZZ101 150 1", "ZZ102 90 1");

    assertThat(shown(paid)).containsExactly("8000 COZZ001=5000 PRZZ002=2000", "6000 COZZ001=3000");
    assertThat(paid.paidCents()).isEqualTo(14000);
  }

  @ParameterizedTest
  @CsvSource({
    "05, 0 COZZ010=15000, 0 COZZ010=9000, 4",
    "06, 0 COZZ011=15000, 0 COZZ011=9000, 4",
    "07, 0 COZZ012=15000, 0 COZZ012=9000, 4",
    "08, 8000 COZZ001=5000 PRZZ003=2000, 0 COZZ015=9000, 1",
    "14, 8000 COZZ001=5000 PRZZ003=2000, 0 COZZ013=9000, 1",
    "18, 0 COZZ001=5000 PRZZ002=10000, 0 COZZ001=3000 PRZZ002=6000, 1",
    "99, 8000 COZZ001=5000 PRZZ003=2000, 4800 COZZ001=3000 PRZZ003=1200, 1"
  })
  void theMemberChoosesTheAnswer(String ending, String first, String second, String status) {
    Decision decided = decided(ending, "ZZ101 150 1", "ZZ102 90 1");

    assertThat(shown(decided)).containsExactly(first, second);
    assertThat(decided.status()).isEqualTo(status);
  }

  @ParameterizedTest
  @CsvSource({
    "10, 6000 COZZ001=5000 PRZZ003=4000, 6000 4000",
    "11, 0 COZZ001=5000 PRZZ003=10000, 0 10000"
  })
  void takesBackWhatItPaidAndAnswersAgain(String ending, String answer, String paidAndPatient) {
    Decision paid = decided(ending, "ZZ101 150 1");
    Decision back = paid.reversed();
    Decision again = paid.corrected();

    assertThat(shown(paid)).containsExactly("8000 COZZ001=5000 PRZZ003=2000");
    assertThat(shown(back)).containsExactly("-8000 COZZ001=-5000 PRZZ003=-2000");
    assertThat(back.status() + " " + back.chargeCents()).isEqualTo("22 -15000");
    assertThat(shown(again)).containsExactly(answer);
    assertThat(again.status()).isEqualTo("1");
    assertThat(again.paidCents() + " " + again.patientCents()).isEqualTo(paidAndPatient);
  }

  @Test
  void paysTooLittle() {
    Decision paid = decided("09", "ZZ201 300 2", "ZZ202 90 1");

    assertThat(paid.paidCents()).isEqualTo(24311);
    assertThat(paid.patientCents()).isZero();
  }

  @ParameterizedTest
  @CsvSource({
    "ZZ103 150 3, 10999",
    "ZZ201 200 2, 20000",
    "ZZ101:Z1 150 1, 8500",
    "ZZ204 60 1, 7250",
    "ZZ999 100 1, 6250"
  })
  void aPriceComesFromItsOwnList(String line, long allowed) {
    Bill bill = Bill.read(bill("01", line).getBytes(US_ASCII)).getFirst();

    assertThat(PRICES.allowed(bill)).containsExactly(allowed);
  }

  @Test
  void theSecondServiceOfAGroupIsPaidByHalf() {
    Bill bill = Bill.read(bill("01", "ZZ202 90 1", "ZZ201 300 2").getBytes(US_ASCII)).getFirst();

    assertThat(PRICES.allowed(bill)).containsExactly(4500L, 22000L);
  }

  @Test
  void aPriceNobodyAgreedIsSixtyPercent() {
    Bill bill =
        Bill.read(bill("01", "ZZ101 150 1").replace("ZZPAY01", "ZZPAY09").getBytes(US_ASCII))
            .getFirst();

    assertThat(PRICES.allowed(bill)).containsExactly(9000L);
  }

  @Test
  void aClaimWithoutServicesIsNoBill() {
    assertThat(Bill.read(bill("01").getBytes(US_ASCII))).isEmpty();
  }
}
