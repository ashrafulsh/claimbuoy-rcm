package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.RemitLine.Clinic;
import io.claimbuoy.testkit.RoundTrips;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import({Desk.class, RemitLine.class, RemitLine.Breaker.class, RoundTrips.class})
class RemitIT {

  @Autowired private Desk desk;
  @Autowired private RemitLine line;
  @Autowired private RoundTrips trips;
  @Autowired private io.claimbuoy.edi.application.RemitIntake intake;

  private Clinic clinic;

  @BeforeEach
  void open() {
    clinic = line.open();
  }

  @Test
  void aFileIsReadWithItsSum() {
    line.read(
        clinic,
        RemitFile.of(
            7,
            "231.25",
            RemitFile.TWO_LINES,
            RemitFile.CLAIM_LEVEL,
            RemitFile.entries("L6:ZZ1*-1.25*WO:ZZ2*40")));

    assertThat(line.remittance(clinic))
        .containsEntry("state", "RELEASED")
        .containsEntry("total_cents", 23125L)
        .containsEntry("claims_cents", 27000L)
        .containsEntry("provider_adj_cents", 3875L)
        .containsEntry("claim_count", 2)
        .containsEntry("held_count", 0)
        .containsEntry("payer_id", clinic.payer())
        .containsEntry("practice_id", clinic.practice())
        .containsEntry("trace_no", "ZZEFT1");
    assertThat(line.issues(clinic)).isEmpty();
    assertThat(desk.count(clinic.office(), "remit_line")).isEqualTo(4);
    assertThat(desk.count(clinic.office(), "remit_adjustment")).isEqualTo(7);
  }

  @Test
  void providerEntriesAreInTheHeader() {
    line.read(
        clinic,
        RemitFile.of(
            7,
            "231.25",
            RemitFile.TWO_LINES,
            RemitFile.CLAIM_LEVEL,
            RemitFile.entries("L6:ZZ1*-1.25*WO:ZZ2*40")));

    List<JsonNode> told = line.told(clinic);
    assertThat(RemitLine.types(told))
        .containsExactly(
            "RemittanceReceived",
            "RemittanceClaimReceived",
            "RemittanceClaimReceived",
            "RemittanceCompleted");
    JsonNode header = told.getFirst().path("payload");
    assertThat(header.path("totalCents").asLong()).isEqualTo(23125);
    assertThat(header.path("practiceId").asString()).isEqualTo(clinic.practice().toString());
    assertThat(header.path("providerAdjustments"))
        .extracting(
            entry ->
                entry.path("reason").asString()
                    + " "
                    + entry.path("reference").asString()
                    + " "
                    + entry.path("amountCents").asLong())
        .containsExactly("L6 ZZ1 -125", "WO ZZ2 4000");
  }

  @Test
  void aHeldClaimIsComplete() {
    line.read(clinic, RemitFile.of(7, "75", RemitFile.HELD));

    JsonNode claim = line.told(clinic).get(1).path("payload");
    assertThat(claim.path("held").asBoolean()).isTrue();
    assertThat(claim.path("issues"))
        .isEqualTo(
            JsonMapper.shared()
                .readTree(
                    """
                    [{"code": "LINE_UNBALANCED", "expectedCents": 8000, "foundCents": 7500, "line": 1},
                     {"code": "CLAIM_UNBALANCED", "expectedCents": 8000, "foundCents": 7500}]
                    """));
    assertThat(claim.path("lines"))
        .singleElement()
        .satisfies(
            one -> {
              assertThat(one.path("code").asString()).isEqualTo("ZZ101");
              assertThat(one.path("paidCents").asLong()).isEqualTo(7500);
              assertThat(one.path("adjustments")).hasSize(2);
            });
  }

  @Test
  void oneHeldClaimDoesNotHoldTheRest() {
    String[][] claims =
        IntStream.rangeClosed(1, 10)
            .mapToObj(
                at ->
                    at == 4
                        ? RemitFile.claim("PCN4", "*80", "*75", "*20*12", "*20*12")
                        : RemitFile.claim("PCN" + at))
            .toArray(String[][]::new);

    line.read(clinic, RemitFile.of(7, "795", claims));

    assertThat(line.states(clinic)).containsExactly("RELEASED");
    assertThat(line.told(clinic))
        .filteredOn(one -> one.path("eventType").asString().equals("RemittanceClaimReceived"))
        .extracting(one -> one.path("payload"))
        .hasSize(10)
        .filteredOn(claim -> claim.path("held").asBoolean())
        .extracting(claim -> claim.path("position").asInt())
        .containsExactly(4);
  }

  @Test
  void aWrongTotalHoldsAll() {
    line.read(clinic, RemitFile.of(7, "80.01", RemitFile.SIMPLE));

    assertThat(line.remittance(clinic))
        .containsEntry("state", "HELD")
        .containsEntry("reason", "TOTAL_UNBALANCED");
    assertThat(line.issues(clinic)).containsExactly("REMITTANCE TOTAL_UNBALANCED 8000 8001");
    assertThat(line.told(clinic)).isEmpty();
    UUID id = (UUID) line.remittance(clinic).get("id");
    assertThat(line.press(clinic, id, "release").statusCode()).isEqualTo(409);
    assertThat(line.told(clinic)).isEmpty();
  }

  @Test
  void aPaymentOfNothingIsValid() {
    line.read(
        clinic,
        RemitFile.of(
            7, "0", RemitFile.REVERSAL, RemitFile.CORRECTION, RemitFile.entries("FB:ZZ1*-20")));

    assertThat(line.states(clinic)).containsExactly("RELEASED");
  }

  @Test
  void aNumberWithAThirdDecimalIsNoMoney() {
    line.given(clinic, RemitFile.of(7, "80.001", RemitFile.SIMPLE));

    assertThat(desk.count(clinic.office(), "remittance")).isZero();
    assertThat(line.told(clinic)).isEmpty();
  }

  @Test
  void aCutFileLeavesNothing() {
    byte[] whole = RemitFile.of(7, "80", RemitFile.SIMPLE);
    line.given(clinic, java.util.Arrays.copyOf(whole, whole.length * 9 / 10));

    assertThat(desk.states(clinic.office())).containsExactly("QUARANTINED");
    assertThat(desk.count(clinic.office(), "remittance")).isZero();
  }

  @Test
  void aTransactionWithAFaultIsNotReadAndTheOthersAre() {
    String text =
        new String(
            RemitFile.file()
                .pays("80", RemitFile.SIMPLE)
                .trace("ZZEFT2")
                .pays("140", RemitFile.TWO_LINES)
                .at(7),
            java.nio.charset.StandardCharsets.US_ASCII);
    UUID file =
        line.given(
            clinic,
            text.replaceFirst("CLP\\*PCN1\\*1\\*150", "CLP*PCN1*1*15X")
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    line.untilSettled(clinic, file);

    assertThat(line.rows(clinic, "select trace_no, state, place from remittance"))
        .containsExactly(Map.of("trace_no", "ZZEFT2", "state", "RELEASED", "place", 1));
  }

  @Test
  void aClaimWithTooManyLinesIsToldWithItsTotalsOnly() {
    String[] claim =
        java.util.stream.Stream.concat(
                java.util.stream.Stream.of("CLP*PCN1*1*201*201**12*ZZICN1"),
                IntStream.rangeClosed(1, 201).mapToObj(at -> "SVC*HC:ZZ101*1*1**1"))
            .toArray(String[]::new);

    line.read(clinic, RemitFile.of(7, "201", claim));

    JsonNode told = line.told(clinic).get(1).path("payload");
    assertThat(told.path("held").asBoolean()).isTrue();
    assertThat(told.path("paidCents").asLong()).isEqualTo(20100);
    assertThat(told.path("lines")).isEmpty();
    assertThat(line.issues(clinic)).containsExactly("CLAIM TOO_MANY_LINES 200 201");
  }

  @Test
  void aPersonSaysWhomThePaymentOfAnUnknownPayeeBelongsTo() {
    line.read(clinic, RemitFile.file().payee("9000000023").pays("80", RemitFile.SIMPLE).at(7));
    UUID id = (UUID) line.remittance(clinic).get("id");
    assertThat(line.remittance(clinic))
        .containsEntry("state", "HELD")
        .containsEntry("reason", "PAYEE_UNKNOWN");
    assertThat(line.told(clinic)).isEmpty();
    String owner =
        "{\"reason\":\"The new office of the clinic\",\"practiceId\":\"%s\"}"
            .formatted(clinic.practice());

    assertThat(line.call(clinic, "POST", "/" + id + "/assign", owner, "POSTER").statusCode())
        .isEqualTo(403);
    assertThat(
            line.call(
                    clinic,
                    "POST",
                    "/" + id + "/assign",
                    owner.replace(clinic.practice().toString(), UUID.randomUUID().toString()),
                    "TENANT_ADMIN")
                .statusCode())
        .isEqualTo(422);
    var assigned = line.call(clinic, "POST", "/" + id + "/assign", owner, "TENANT_ADMIN");
    assertThat(assigned.statusCode()).as(assigned.body()).isEqualTo(200);
    line.untilSettled(clinic, (UUID) line.remittance(clinic).get("raw_file_id"));

    assertThat(line.states(clinic)).containsExactly("RELEASED");
    for (String table :
        List.of("remittance", "remit_claim", "remit_line", "remit_adjustment", "remit_issue")) {
      assertThat(line.rows(clinic, "select distinct practice_id from " + table))
          .as(table)
          .containsExactly(Map.of("practice_id", clinic.practice()));
    }
    assertThat(line.told(clinic)).hasSize(3);
    assertThat(line.call(clinic, "POST", "/" + id + "/assign", owner, "TENANT_ADMIN").statusCode())
        .isEqualTo(409);
  }

  @Test
  void aPayerMayNotSpeakForAnother() {
    line.read(clinic, RemitFile.file().payer("ZZPAY02").pays("80", RemitFile.SIMPLE).at(7));
    line.read(
        clinic,
        RemitFile.file().payer("").trace("ZZEFT2").pays("80", RemitFile.claim("PCN2")).at(8));

    assertThat(line.states(clinic)).containsExactly("HELD", "RELEASED");
    assertThat(line.issues(clinic)).containsExactly("REMITTANCE PAYER_UNKNOWN");
  }

  @Test
  void aPayeeOfAnotherTenantIsUnknown() {
    Clinic other = line.open();
    line.practice(other.office(), "9000000023");

    line.read(clinic, RemitFile.file().payee("9000000023").pays("80", RemitFile.SIMPLE).at(7));

    assertThat(line.remittance(clinic)).containsEntry("reason", "PAYEE_UNKNOWN");
    assertThat(desk.count(other.office(), "remittance")).isZero();
  }

  @Test
  void theNameOfAPatientIsSealedAndShownOnlyWithTheClaims() {
    line.read(clinic, RemitFile.of(7, "80", RemitFile.SIMPLE));
    UUID id = (UUID) line.remittance(clinic).get("id");

    byte[] sealed =
        (byte[]) line.rows(clinic, "select names_enc from remit_claim").getFirst().get("names_enc");
    assertThat(new String(sealed, java.nio.charset.StandardCharsets.ISO_8859_1))
        .doesNotContain("TESTERSON");
    assertThat(line.told(clinic).toString()).doesNotContain("TESTERSON");
    assertThat(line.call(clinic, "GET", "/" + id, null, "POSTER").body())
        .doesNotContain("TESTERSON");
    assertThat(line.call(clinic, "GET", "/" + id + "/claims", null, "POSTER").body())
        .contains("\"patientName\":\"TESTERSON, WOBBLE\"", "\"pcn\":\"PCN1\"");
    assertThat(
            line.rows(clinic, "select outcome from audit_log where action = 'REMITTANCE_VIEWED'"))
        .hasSize(1);
  }

  @Test
  void theListFindsAPaymentByItsNumberStateAndAmount() {
    line.read(
        clinic,
        RemitFile.file()
            .pays("80", RemitFile.SIMPLE)
            .trace("ZZEFT2")
            .pays("140", RemitFile.TWO_LINES)
            .at(7));

    for (String query :
        List.of(
            "trace=ZZEFT2",
            "totalCents=14000",
            "limit=1&state=RELEASED&payerId=" + clinic.payer())) {
      assertThat(line.call(clinic, "GET", "?" + query, null, "FINANCE_MANAGER").body())
          .as(query)
          .contains("\"trace\":\"ZZEFT2\"")
          .doesNotContain("\"trace\":\"ZZEFT1\"");
    }
    assertThat(line.call(clinic, "GET", "", null, "CODER").statusCode()).isEqualTo(403);
  }

  @Test
  void aChunkOfManyClaimsIsStoredAndToldAsOneOfOne() {
    int one = keeping(1);
    int many = keeping(50);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one).isLessThanOrEqualTo(8);
  }

  private int keeping(int claims) {
    Clinic at = line.open();
    byte[] content =
        RemitFile.of(
            7,
            Integer.toString(75 * claims),
            IntStream.rangeClosed(1, claims)
                .mapToObj(number -> RemitFile.claim("PCN" + number, "*80", "*75"))
                .toArray(String[][]::new));
    line.read(at, content);
    List<io.claimbuoy.edi.application.RemitItem> items = new java.util.ArrayList<>();
    UUID file = desk.received(at.office(), RemitFile.file().trace("ZZEFT2").pays("1").at(8));
    UUID first = (UUID) line.remittance(at).get("raw_file_id");
    Desk.inside(
        at.office().tenant(),
        () -> {
          try (var read = intake.open(first)) {
            for (var item = read.next(); item != null; item = read.next()) {
              items.add(item);
            }
            return null;
          } catch (java.io.IOException broken) {
            throw new java.io.UncheckedIOException(broken);
          }
        });
    int kept =
        trips.during(
            () ->
                desk.read(
                    at.office(),
                    () -> {
                      intake.keep(file, items);
                      return null;
                    }));
    assertThat(desk.count(at.office(), "remit_claim")).isEqualTo(2L * claims);
    return kept;
  }
}
