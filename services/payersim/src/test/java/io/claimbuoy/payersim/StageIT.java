package io.claimbuoy.payersim;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@ContextConfiguration(initializers = PayersimServices.class)
@TestPropertySource(properties = "server.port=22481")
class StageIT {

  @LocalServerPort private int port;

  private Mail mail;

  @BeforeEach
  void anotherMailbox() {
    mail = new Mail(port, "p" + UUID.randomUUID().toString().substring(0, 20));
  }

  @Test
  void anAnswerComesWhenItsTimeIsAdvanced() {
    mail.put("a.837", Mail.claims(7, "0001"));
    assertThat(offered()).isEmpty();
    assertThat(JsonPath.<Integer>read(mail.admin("open", "{}").body(), "$.waitingAnswers"))
        .isEqualTo(1);

    HttpResponse<String> advanced = mail.admin("advance", "{}");

    assertThat(advanced.body()).isEqualTo("{\"answers\":1}");
    assertThat(mail.admin("advance", "{}").body()).isEqualTo("{\"answers\":0}");
    Map<String, Object> answer = offered().getFirst();
    String content = mail.get("/out/" + answer.get("id")).body();
    assertThat(content).contains("AK1*HC*3*", "AK2*837*0001*", "IK5*A~");
    assertThat(mail.post("/out/" + answer.get("id") + "/confirm").statusCode()).isEqualTo(204);
    assertThat(mail.post("/out/" + answer.get("id") + "/confirm").statusCode()).isEqualTo(204);
    assertThat(offered()).isEmpty();
  }

  @Test
  void aSwitchRefusesEveryEnvelope() {
    mail.admin("envelopes", "{\"rejects\": true}");
    mail.put("a.837", Mail.claims(7, "0001"));
    mail.admin("advance", "{}");

    String content = mail.get("/out/" + offered().getFirst().get("id")).body();
    assertThat(content).contains("TA1*000000007*261225*1015*R*006~").doesNotContain("GS*");
  }

  @Test
  void showsTheClaimsOfAFileOnce() {
    mail.put("a.837", Mail.oneClaim(7));
    mail.put("a.837", Mail.oneClaim(7));

    String shown = mail.admin("open", "{}").body();

    assertThat(JsonPath.<List<Integer>>read(shown, "$.files[*].claims")).containsExactly(1);
    assertThat(JsonPath.<List<Map<String, Object>>>read(shown, "$.claims"))
        .singleElement()
        .satisfies(
            claim ->
                assertThat(claim)
                    .containsEntry("memberId", "ZZM0000001")
                    .containsEntry("pcn", "0123456789ABCDEFG")
                    .containsEntry("frequency", "1")
                    .containsEntry("chargeCents", 15000)
                    .containsEntry("answered", false)
                    .hasEntrySatisfying(
                        "payerRef", number -> assertThat((String) number).matches("ZZC[0-9]{10}")));
  }

  @Test
  void aRefusedEnvelopeLeavesNoClaim() {
    mail.admin("envelopes", "{\"rejects\": true}");

    mail.put("a.837", Mail.oneClaim(7));

    assertThat(JsonPath.<List<Object>>read(mail.admin("open", "{}").body(), "$.claims")).isEmpty();
  }

  @Test
  void theFrontDoorAnswersForEachClaim() {
    mail.put("a.837", Mail.oneClaim(7));

    assertThat(mail.admin("advance", "{}").body()).isEqualTo("{\"answers\":2}");

    assertThat(files().getFirst()).contains("IK5*A~");
    String number = JsonPath.read(mail.admin("open", "{}").body(), "$.claims[0].payerRef");
    assertThat(files().getLast())
        .contains("GS*HN*", "TRN*2*0123456789ABCDEFG~", "STC*ZZA2:ZZS02*", "REF*1K*" + number + "~")
        .doesNotContain("ZZA3");
  }

  @Test
  void aMemberEndingInFourIsRefusedTheFirstTimeOnly() {
    mail.put("a.837", ending(7, "04"));
    mail.put("b.837", ending(8, "04"));
    mail.admin("advance", "{}");

    List<String> answers = files().stream().filter(text -> text.contains("*HN*")).toList();

    assertThat(answers).hasSize(2);
    assertThat(answers.getFirst()).contains("STC*ZZA3:ZZS01:IL*").doesNotContain("REF*1K");
    assertThat(answers.getLast()).contains("STC*ZZA2:ZZS02*", "REF*1K*ZZC");
    assertThat(
            JsonPath.<List<Boolean>>read(mail.admin("open", "{}").body(), "$.claims[*].answered"))
        .containsExactly(false, true);
  }

  private static byte[] ending(int controlNumber, String digits) {
    return new String(Mail.oneClaim(controlNumber), US_ASCII)
        .replace("ZZM0000001", "ZZM00000" + digits)
        .getBytes(US_ASCII);
  }

  private static byte[] billed(int controlNumber, String digits) {
    return new String(ending(controlNumber, digits), US_ASCII)
        .replace("CLM*", "NM1*PR*2*DEMO PAYER*****PI*ZZPAY09~\nCLM*")
        .replace(
            "SE*5*0001~",
            """
            LX*1~
            SV1*HC:ZZ101*100*UN*1***1~
            LX*2~
            SV1*HC:ZZ102*50*UN*1***1~
            SE*10*0001~""")
        .getBytes(US_ASCII);
  }

  private List<String> payments(String digits) {
    mail.put("a.837", billed(7, digits));
    mail.admin("advance", "{}");
    return files().stream().filter(text -> text.contains("GS*HP*")).toList();
  }

  @Test
  void aClaimIsPaidPerContract() {
    assertThat(payments("01"))
        .singleElement(InstanceOfAssertFactories.STRING)
        .contains("BPR*I*72.00*", "*0123456789ABCDEFG*1*150.00*72.00*18.00*12*ZZC");
  }

  @Test
  void aPaymentThatDoesNotBalanceIsTenDollarsTooMuch() {
    assertThat(payments("15"))
        .singleElement(InstanceOfAssertFactories.STRING)
        .contains("BPR*I*82.00*", "*1*150.00*72.00*18.00*12*ZZC");
  }

  @Test
  void aPaymentCanComeTwice() {
    List<String> twice = payments("16");

    assertThat(twice).hasSize(2).containsOnly(twice.getFirst());
  }

  @Test
  void aClaimCanBeSplitOverTwoPayments() {
    List<String> parts = payments("17");

    assertThat(parts).hasSize(2);
    assertThat(parts.getFirst()).contains("BPR*I*48.00*", "ZZ101").doesNotContain("ZZ102");
    assertThat(parts.getLast()).contains("BPR*I*24.00*", "ZZ102").doesNotContain("ZZ101");
  }

  private List<String> later(int controlNumber, String digits) {
    mail.put(controlNumber + ".837", billed(controlNumber, digits));
    mail.admin("advance", "{}");
    return files().stream().filter(text -> text.contains("GS*HP*")).toList();
  }

  @Test
  void aCorrectionComesWithTheNextAdvanceAndIsCarriedToTheNextPayment() {
    assertThat(payments("10"))
        .singleElement(InstanceOfAssertFactories.STRING)
        .contains("BPR*I*72.00*", "*1*150.00*72.00*18.00*12*ZZC");

    mail.admin("advance", "{}");
    List<String> both = files().stream().filter(text -> text.contains("GS*HP*")).toList();
    assertThat(both).hasSize(2);
    String trace = both.getLast().replaceAll("(?s).*TRN\\*1\\*(ZZT[0-9]+)\\*.*", "$1");
    assertThat(both.getLast())
        .contains(
            "BPR*I*0.00*",
            "*22*-150.00*-72.00*-18.00*12*ZZC",
            "*1*150.00*54.00*36.00*12*ZZC",
            "*FB:" + trace + "*-18.00~");

    assertThat(later(8, "01").getLast())
        .contains("BPR*I*54.00*", "*1*150.00*72.00*18.00*", "*FB:" + trace + "*18.00~");
    assertThat(later(9, "01").getLast()).contains("BPR*I*72.00*").doesNotContain("PLB*");
  }

  @Test
  void anAnnouncedTakebackIsCollectedOnlyAfterItsAnnouncement() {
    payments("11");
    mail.put("b.837", billed(8, "01"));
    mail.admin("advance", "{}");
    assertThat(files().getLast()).contains("BPR*I*72.00*").doesNotContain("PLB*");

    mail.admin("advance", "{}");
    assertThat(files().getLast())
        .contains("BPR*I*0.00*", "*1*150.00*0.00*90.00*12*ZZC")
        .containsPattern("\\*WO:ZZC[0-9]{10}\\*-72\\.00~");

    assertThat(later(9, "01").getLast())
        .contains("BPR*I*0.00*")
        .containsPattern("\\*WO:ZZC[0-9]{10}\\*72\\.00~");
  }

  private List<String> files() {
    return offered().stream().map(file -> mail.get("/out/" + file.get("id")).body()).toList();
  }

  @Test
  void anAnswerIsNotAnswered() {
    mail.admin("samples", "{\"sample\": \"SYNTAX_ANSWER\"}");
    String answer = mail.get("/out/" + offered().getFirst().get("id")).body();

    assertThat(mail.put("b.txt", answer.getBytes()).statusCode()).isEqualTo(201);

    assertThat(mail.admin("advance", "{}").body()).isEqualTo("{\"answers\":0}");
  }

  @Test
  void theSameFileIsOfferedAgain() {
    assertThat(mail.admin("again", "{}").statusCode()).isEqualTo(409);
    mail.admin("samples", "{\"sample\": \"SYNTAX_ANSWER\"}");

    mail.admin("again", "{}");

    assertThat(offered())
        .hasSize(2)
        .extracting(file -> file.get("sha256"))
        .containsOnly(offered().getFirst().get("sha256"));
  }

  @Test
  void theLastFileIsOfferedUnderANewControlNumber() {
    assertThat(mail.admin("again-renumbered", "{}").statusCode()).isEqualTo(409);
    mail.admin("samples", "{\"sample\": \"SYNTAX_ANSWER\"}");

    assertThat(mail.admin("again-renumbered", "{}").statusCode()).isEqualTo(204);

    List<String> files =
        offered().stream().map(file -> mail.get("/out/" + file.get("id")).body()).toList();
    assertThat(files).hasSize(2);
    String old = files.get(0).substring(90, 99);
    String renumbered = files.get(1).substring(90, 99);
    assertThat(renumbered).isNotEqualTo(old);
    assertThat(files.get(1)).endsWith("*" + renumbered + "~\n");
    assertThat(files.get(1).replace("*" + renumbered, "*" + old)).isEqualTo(files.get(0));
  }

  @Test
  void samplesMisbehaveAsTheySay() {
    mail.admin("samples", "{\"sample\": \"REUSED_NUMBER\"}");
    mail.admin("samples", "{\"sample\": \"BROKEN\"}");
    mail.admin("samples", "{\"sample\": \"ASKS_FOR_ANSWER\"}");

    List<String> files =
        offered().stream().map(file -> mail.get("/out/" + file.get("id")).body()).toList();
    assertThat(files).hasSize(4);
    assertThat(files.get(0).substring(90, 99)).isEqualTo(files.get(1).substring(90, 99));
    assertThat(files.get(0)).isNotEqualTo(files.get(1));
    assertThat(files.get(2)).doesNotContain("IEA");
    assertThat(files.get(3).charAt(100)).isEqualTo('1');
    assertThat(files.get(3)).contains("IEA");
    assertThat(mail.admin("samples", "{}").statusCode()).isEqualTo(422);
  }

  @Test
  void anotherPageCannotPressTheButtons() {
    String path = "/sim/admin/" + mail.partner() + "/again";

    assertThat(
            Mail.plain(
                    mail.request(path)
                        .header("Origin", "http://evil.example")
                        .POST(BodyPublishers.noBody()))
                .statusCode())
        .isEqualTo(403);
    String hidden = path.replace("/sim/", "/%73im/");
    assertThat(
            Mail.plain(
                    mail.request(hidden)
                        .header("Origin", "http://evil.example")
                        .POST(BodyPublishers.noBody()))
                .statusCode())
        .isEqualTo(403);
    assertThat(Mail.plain(new Mail(port, "x").request("/sim").GET()).body())
        .contains("Partner simulator");
    HttpResponse<String> byName =
        Mail.plain(
            java.net.http.HttpRequest.newBuilder(
                java.net.URI.create("http://localhost:" + port + "/sim")));
    assertThat(byName.statusCode()).isEqualTo(403);
  }

  private List<Map<String, Object>> offered() {
    return JsonPath.read(mail.get("/out").body(), "$.files");
  }
}
