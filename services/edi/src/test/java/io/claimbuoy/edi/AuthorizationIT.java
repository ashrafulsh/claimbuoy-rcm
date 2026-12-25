package io.claimbuoy.edi;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.Authorizations;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.RoundTrips;
import io.claimbuoy.testkit.SignedTokens;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest
@ContextConfiguration(initializers = EdiServices.class)
@Import({Desk.class, RoundTrips.class})
class AuthorizationIT {

  private static final String MEMBER = "ZZM0000001";

  @Autowired private Desk desk;
  @Autowired private JdbcClient database;
  @Autowired private Authorizations authorizations;
  @Autowired private RoundTrips trips;

  private final UUID payer = UUID.randomUUID();
  private final UUID request = UUID.randomUUID();
  private Office office;

  @BeforeEach
  void openAnOffice() {
    office = desk.openFor(payer);
    office.mailbox().fhir =
        asked -> fhir(asked, "\"outcome\":\"complete\",\"preAuthRef\":\"ZZA77\"");
  }

  @ParameterizedTest
  @CsvSource({"X12_278, realtime, 278-", "FHIR, fhir/Claim/$submit, fhir-"})
  void theSameRequestGoesByTheRouteOfThePayer(String route, String path, String name) {
    known(request, route);

    ask(request, 0);
    ask(request, 0);

    assertThat(office.mailbox().calls).containsExactly("POST " + path);
    assertThat(events()).hasSize(1);
    assertThat(events().getFirst()).contains("APPROVED", "ZZA77", request.toString());
    assertThat(desk.states(office)).containsExactlyInAnyOrder("SENT", "PROCESSED");
    assertThat(names()).hasSize(2).allMatch(one -> one.startsWith(name));
  }

  @ParameterizedTest
  @CsvSource({"X12_278, realtime, realtime", "FHIR, fhir/Claim/$submit, fhir/Claim/$inquire"})
  void aPendedRequestIsAskedAgain(String route, String first, String second) {
    known(request, route);
    office.mailbox().decided = "HCR*A4";
    office.mailbox().fhir = asked -> fhir(asked, "\"outcome\":\"queued\"");
    ask(request, 0);
    office.mailbox().decided = "HCR*A1*ZZA5";
    office.mailbox().fhir =
        asked -> fhir(asked, "\"outcome\":\"complete\",\"preAuthRef\":\"ZZA5\"");
    ask(request, 1);

    assertThat(office.mailbox().calls).containsExactly("POST " + first, "POST " + second);
    assertThat(events()).hasSize(2);
    assertThat(events().getFirst()).contains("PENDED").doesNotContain("number");
    assertThat(events().getLast()).contains("APPROVED", "ZZA5");
  }

  @Test
  void aSilentPayerIsLeftUntilTheNextRound() {
    known(request, "X12_278");
    office.mailbox().refuseWith = 504;

    for (int number = 1; number < 4; number++) {
      assertThatThrownBy(() -> ask(request, 0)).isInstanceOf(PartnerAway.class);
    }
    ask(request, 0);

    assertThat(events()).isEmpty();
    office.mailbox().refuseWith = 0;
    ask(request, 1);
    assertThat(events()).hasSize(1);
  }

  @Test
  void aRequestThatWasNeverAnsweredIsSubmittedAgain() {
    known(request, "FHIR");
    office.mailbox().refuseWith = 504;
    assertThatThrownBy(() -> ask(request, 0)).isInstanceOf(PartnerAway.class);
    office.mailbox().refuseWith = 0;

    ask(request, 1);

    assertThat(office.mailbox().calls)
        .containsOnly("POST fhir/Claim/$submit")
        .hasSizeGreaterThan(1);
    assertThat(events()).hasSize(1);
  }

  @Test
  void theDaysOfTheWholeAnswerAreInTheEvent() {
    known(request, "FHIR");
    office.mailbox().fhir =
        asked ->
            fhir(
                asked,
                "\"outcome\":\"complete\",\"preAuthRef\":\"ZZA1\","
                    + "\"preAuthPeriod\":{\"start\":\"2027-01-04\",\"end\":\"2027-01-31\"}");

    ask(request, 0);

    assertThat(events()).hasSize(1).allSatisfy(AuthorizationIT::isAsAgreedAndNamesNobody);
    assertThat(events().getFirst()).contains("\"lastDay\": \"2027-01-31\"");
  }

  @Test
  void aPushedFileAboutOthersChangesNothing() {
    known(request, "X12_278");
    office.mailbox().decided = "HCR*A4";
    ask(request, 0);

    desk.process(
        office,
        desk.received(
            office, pushed(703, List.of(UUID.randomUUID(), UUID.randomUUID()), "HCR*A3")));

    assertThat(events()).hasSize(1);
  }

  @Test
  void aRefusalOfThePartnerIsAnAnswer() {
    known(request, "FHIR");
    office.mailbox().fhirStatus = 400;
    office.mailbox().fhir =
        asked ->
            """
            {"resourceType":"OperationOutcome","issue":[
              {"severity":"error","code":"invalid","diagnostics":"WOBBLE is unknown"}]}
            """
                .getBytes(UTF_8);

    ask(request, 0);

    assertThat(events()).hasSize(1).allSatisfy(AuthorizationIT::isAsAgreedAndNamesNobody);
    assertThat(events().getFirst()).contains("FAILED", "REFUSED", "invalid");
    assertThat(texts(request)).containsExactly("WOBBLE is unknown");
  }

  @Test
  void aHugeAnswerIsNotKept() {
    known(request, "FHIR");
    office.mailbox().fhir = asked -> new byte[30 * 1024 * 1024];

    assertThatThrownBy(() -> ask(request, 0)).isInstanceOf(PartnerAway.class);

    assertThat(desk.states(office)).containsExactly("PREPARED");
  }

  @Test
  void anAddressInsideAnAnswerIsNeverCalled() {
    known(request, "FHIR");
    String outside = StubPartner.LOCAL.origin() + "/mailbox/secret/out";
    office.mailbox().fhir =
        asked ->
            fhir(
                asked,
                "\"outcome\":\"complete\",\"preAuthRef\":\"ZZA1\",\"request\":{\"reference\":\""
                    + outside
                    + "\"},\"insurer\":{\"reference\":\""
                    + outside
                    + "\"}");

    ask(request, 0);

    assertThat(events().getFirst()).contains("APPROVED");
    assertThat(StubPartner.LOCAL.mailbox("secret").calls).isEmpty();
  }

  @Test
  void anAnswerToAnotherRequestDoesNotCount() {
    known(request, "FHIR");
    office.mailbox().fhir =
        asked ->
            fhir(
                asked.replace("\"value\":\"CB", "\"value\":\"CBXXXX"),
                "\"outcome\":\"complete\",\"preAuthRef\":\"ZZA1\"");

    ask(request, 0);

    assertThat(events().getFirst()).contains("UNCLEAR").doesNotContain("ZZA1");
  }

  @Test
  void whatCannotBeAskedHasFailed() {
    known(request, "X12_278", Map.of("payerId", UUID.randomUUID()));
    ask(request, 0);
    UUID other = UUID.randomUUID();
    known(other, "X12_278", Map.of("payerName", "Zorb~latt"));
    ask(other, 0);

    assertThat(events()).hasSize(2).allSatisfy(AuthorizationIT::isAsAgreedAndNamesNobody);
    assertThat(events().getFirst()).contains("NO_PARTNER");
    assertThat(events().getLast()).contains("NOT_WRITABLE");
    assertThat(desk.count(office, "inquiry")).isZero();
  }

  @Test
  void anAnswerThatThePartnerPushesIsTaken() {
    known(request, "X12_278");
    office.mailbox().decided = "HCR*A4";
    ask(request, 0);

    desk.process(
        office,
        desk.received(office, pushed(701, List.of(request), "HCR*A1*ZZA9~\nMSG*CALL WOBBLE")));

    assertThat(events()).hasSize(2).allSatisfy(AuthorizationIT::isAsAgreedAndNamesNobody);
    assertThat(events().getLast()).contains("APPROVED", "ZZA9");
    assertThat(texts(request)).containsExactly("CALL WOBBLE");
  }

  @Test
  void anotherPartnerCannotAnswer() {
    known(request, "X12_278");
    office.mailbox().decided = "HCR*A4";
    ask(request, 0);
    Office stranger = desk.open(office.tenant());

    desk.process(stranger, desk.received(stranger, pushed(702, List.of(request), "HCR*A1*ZZA9")));

    assertThat(events()).hasSize(1);
  }

  @Test
  void manyPushedAnswersAreStoredAsOneIs() {
    int one = pushing(1, 800);
    int many = pushing(50, 801);

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one);
  }

  private int pushing(int rows, int number) {
    office.mailbox().decided = "HCR*A4";
    List<UUID> requests = IntStream.range(0, rows).mapToObj(ignored -> UUID.randomUUID()).toList();
    requests.forEach(
        id -> {
          known(id, "X12_278");
          ask(id, 0);
        });
    UUID file = desk.received(office, pushed(number, requests, "HCR*A1*ZZA9"));
    int before = events().size();
    int count = trips.during(() -> desk.process(office, file));
    assertThat(events()).hasSize(before + rows);
    return count;
  }

  private static byte[] pushed(int number, List<UUID> requests, String decided) {
    return Desk.authorizationAnswer(
        number,
        """
        HL*1**20*1~
        NM1*X3*2*QUIBBLE*****PI*ZZPAY03~
        HL*2*1*21*1~
        NM1*1P*2*ZZ DEMO*****XX*9000000015~
        HL*3*2*22*1~
        NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001~
        """
            + IntStream.range(0, requests.size())
                .mapToObj(
                    at ->
                        "HL*%d*3*EV*0~\nTRN*2*%s*9000000015~\n%s~\n"
                            .formatted(at + 4, traceOf(requests.get(at)), decided))
                .collect(Collectors.joining()));
  }

  private static byte[] fhir(String asked, String content) {
    int at = asked.indexOf("\"value\":\"CB") + 9;
    return """
        {"resourceType":"ClaimResponse","identifier":[{"value":"%s"}],%s}
        """
        .formatted(asked.substring(at, at + 20), content)
        .getBytes(UTF_8);
  }

  private void known(UUID id, String route) {
    known(id, route, Map.of());
  }

  private void known(UUID id, String route, Map<String, Object> other) {
    Map<String, Object> question = new HashMap<>();
    question.put("authorizationId", id);
    question.put("practiceId", UUID.randomUUID());
    question.put("trace", traceOf(id));
    question.put("route", route);
    question.put("urgent", false);
    question.put("payerId", payer);
    question.put("payerName", "Zorblatt Mutual (DEMO)");
    question.put("payerCode", "ZZPAY01");
    question.put("providerName", "Quillfeather Family Practice");
    question.put("npi", "9000000015");
    question.put("performer", Map.of("firstName", "Ada", "lastName", "Demo", "npi", "9000000056"));
    question.put("memberId", MEMBER);
    question.put(
        "subscriber",
        Map.of(
            "firstName", "Wobble", "lastName", "Testerson", "birthDate", "1980-02-29", "sex", "U"));
    question.put(
        "lines",
        List.of(
            Map.of(
                "code", "ZZ301", "units", 2, "firstDay", "2027-01-04", "lastDay", "2027-03-31")));
    question.putAll(other);
    SignedTokens.LOCAL.authorization(id, question);
  }

  private static String traceOf(UUID id) {
    return "CB" + id.toString().replace("-", "").substring(0, 18).toUpperCase(Locale.ROOT);
  }

  private void ask(UUID id, int round) {
    Desk.inside(
        office.tenant(),
        () -> {
          authorizations.ask(id, traceOf(id), round);
          return null;
        });
  }

  private List<String> texts(UUID id) {
    return Desk.inside(office.tenant(), () -> authorizations.texts(id));
  }

  private static void isAsAgreedAndNamesNobody(String event) {
    assertThat(EventContract.faults("cb.edi.answer.v1", event)).isEmpty();
    assertThat(event).doesNotContain(MEMBER, "TESTERSON", "Testerson", "WOBBLE");
  }

  private List<String> names() {
    return desk.read(
        office,
        () -> database.sql("select partner_file_name from raw_file").query(String.class).list());
  }

  private List<String> events() {
    return desk.read(
        office,
        () ->
            database
                .sql(
                    "select payload::text from outbox where destination = 'cb.edi.answer.v1' order by seq")
                .query(String.class)
                .list());
  }
}
