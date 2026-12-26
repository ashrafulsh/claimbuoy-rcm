package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.StatusInquiries;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.SignedTokens;
import java.net.http.HttpResponse;
import java.util.HashMap;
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
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import(Desk.class)
class StatusInquiryIT {

  private static final String PCN = "ZZPCN0000001";

  @LocalServerPort private int port;
  @Autowired private Desk desk;
  @Autowired private JdbcClient database;
  @Autowired private StatusInquiries inquiries;

  private final UUID payer = UUID.randomUUID();
  private final UUID inquiry = UUID.randomUUID();
  private final UUID claim = UUID.randomUUID();
  private Office office;

  @BeforeEach
  void openAnOffice() {
    office = desk.openFor(payer);
    SignedTokens.LOCAL.claimStatus(inquiry, question());
  }

  @Test
  void aPendingClaimIsAskedOnceStoredAndToldWithTheClaimAsKey() {
    HttpResponse<String> answer = ask();
    HttpResponse<String> again = ask();

    assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
    assertThat(read(answer, "$.state")).isEqualTo("ANSWERED");
    assertThat(read(answer, "$.statuses[0].category")).isEqualTo("ZZP1");
    assertThat(read(answer, "$.date")).isEqualTo("2026-12-25");
    assertThat(again.body()).isEqualTo(answer.body());
    assertThat(office.mailbox().calls).containsExactly("POST realtime");
    assertThat(desk.states(office)).containsExactlyInAnyOrder("SENT", "PROCESSED");
    assertThat(events()).hasSize(1);
    assertThat(keys()).containsExactly(claim);
  }

  @Test
  void aFinalAnswerNamesThePaidAmountAndThePayerNumber() {
    office.mailbox().reported = "STC*ZZF1:ZZ20*20261225**150*120.25~\nREF*1K*ZZICN1";

    HttpResponse<String> answer = ask();

    assertThat(JsonPath.<Integer>read(answer.body(), "$.paidCents")).isEqualTo(12025);
    assertThat(read(answer, "$.payerClaimNumber")).isEqualTo("ZZICN1");
    assertThat(events()).singleElement().asString().contains("ZZF1", "12025", "ZZICN1");
  }

  @Test
  void aClaimThatThePayerDoesNotFindIsToldAsItSaysIt() {
    office.mailbox().reported = "STC*ZZA3:ZZS01:IL*20261225";

    HttpResponse<String> answer = ask();

    assertThat(read(answer, "$.statuses[0].category")).isEqualTo("ZZA3");
    assertThat(read(answer, "$.statuses[0].entity")).isEqualTo("IL");
  }

  @Test
  void aSilentPayerIsAskedFromTheQueueAndGivenUpAfterFourTries() {
    office.mailbox().refuseWith = 504;

    assertThat(ask().statusCode()).isEqualTo(503);
    for (int number = 1; number <= 4; number++) {
      assertThatThrownBy(this::askAgain).isInstanceOf(PartnerAway.class);
      assertThat(events()).hasSize(number < 4 ? 0 : 1);
    }
    office.mailbox().refuseWith = 0;
    askAgain();

    assertThat(events()).hasSize(2);
    assertThat(events().getFirst()).contains("FAILED", "NO_ANSWER");
    assertThat(events().getLast()).contains("ANSWERED");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "STC*ZZF1:ZZ20*20261225~\nREF*EJ*ZZOTHER",
        "STC*ZZF1:ZZ20*20261225~\nHL*5*2*22*0~\nNM1*IL*1*TESTERSON*OTHER****MI*ZZM2~\nTRN*2*ZZ9"
      })
  void anAnswerAboutAnotherClaimOrWithWrongLevelsChangesNothing(String reported) {
    office.mailbox().reported = reported;

    HttpResponse<String> answer = ask();

    assertThat(read(answer, "$.state")).isEqualTo("UNCLEAR");
    assertThat(JsonPath.<List<Object>>read(answer.body(), "$.statuses")).isEmpty();
  }

  @Test
  void anAnswerWithWrongLevelsIsQuarantined() {
    office.mailbox().reported =
        "STC*ZZF1:ZZ20*20261225~\nHL*5*2*22*0~\nNM1*IL*1*TESTERSON*OTHER****MI*ZZM2~\nTRN*2*ZZ9";

    ask();

    assertThat(desk.states(office)).containsExactlyInAnyOrder("SENT", "QUARANTINED");
  }

  @Test
  void aPayerWithoutAPartnerCannotBeAsked() {
    Map<String, Object> question = question();
    question.put("payerId", UUID.randomUUID());
    SignedTokens.LOCAL.claimStatus(inquiry, question);

    assertThat(read(ask(), "$.trouble")).isEqualTo("NO_PARTNER");
    assertThat(keys()).containsExactly(claim);
  }

  private void askAgain() {
    Desk.inside(
        office.tenant(),
        () -> {
          inquiries.askAgain(inquiry, claim, InquiryLine.traceOf(inquiry));
          return null;
        });
  }

  private HttpResponse<String> ask() {
    return new InquiryLine(port, payer)
        .askStatus(
            office.tenant(),
            Map.of("inquiryId", inquiry, "claimId", claim, "trace", InquiryLine.traceOf(inquiry)));
  }

  private static String read(HttpResponse<String> answer, String path) {
    return JsonPath.read(answer.body(), path);
  }

  private List<String> events() {
    List<String> events =
        desk.read(
            office,
            () ->
                database
                    .sql(
                        "select payload::text from outbox where destination = 'cb.edi.answer.v1' order by seq")
                    .query(String.class)
                    .list());
    assertThat(events)
        .allSatisfy(
            event -> {
              assertThat(EventContract.faults("cb.edi.answer.v1", event)).isEmpty();
              assertThat(event).doesNotContain("TESTERSON", "WOBBLE", InquiryLine.MEMBER);
            });
    return events;
  }

  private List<UUID> keys() {
    return desk.read(
        office,
        () ->
            database
                .sql(
                    "select split_part(msg_key, ':', 2)::uuid from outbox where destination = 'cb.edi.answer.v1'")
                .query(UUID.class)
                .list());
  }

  private Map<String, Object> question() {
    Map<String, Object> question = new HashMap<>(new InquiryLine(port, payer).wish(inquiry));
    question.keySet().removeAll(List.of("checkId", "serviceType", "onDate"));
    question.put("patientControlNumber", PCN);
    question.put("chargeCents", 15000);
    question.put("firstDay", "2026-12-01");
    question.put("lastDay", "2026-12-03");
    return question;
  }
}
