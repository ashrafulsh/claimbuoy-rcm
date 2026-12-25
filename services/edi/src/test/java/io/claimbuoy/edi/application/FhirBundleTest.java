package io.claimbuoy.edi.application;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.support.DefaultProfileValidationSupport;
import ca.uhn.fhir.validation.FhirValidator;
import ca.uhn.fhir.validation.ResultSeverityEnum;
import io.claimbuoy.edi.domain.AuthorizationFindings;
import io.claimbuoy.edi.domain.AuthorizationFindings.Line;
import io.claimbuoy.edi.domain.AuthorizationFindings.Period;
import io.claimbuoy.edi.domain.AuthorizationFindings.State;
import io.claimbuoy.edi.domain.AuthorizationFindings.Trouble;
import io.claimbuoy.x12.AuthorizationRequest;
import io.claimbuoy.x12.AuthorizationRequest.Performer;
import io.claimbuoy.x12.AuthorizationRequest.Service;
import io.claimbuoy.x12.Claim;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.hl7.fhir.common.hapi.validation.support.CommonCodeSystemsTerminologyService;
import org.hl7.fhir.common.hapi.validation.support.InMemoryTerminologyServerValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.ValidationSupportChain;
import org.hl7.fhir.common.hapi.validation.validator.FhirInstanceValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FhirBundleTest {

  private static final String TRACE = "CB000000000000000007";
  private static final Instant NOW = Instant.parse("2026-12-25T10:15:30.123456Z");
  private static final LocalDate FIRST = LocalDate.of(2027, 1, 4);
  private static final LocalDate LAST = LocalDate.of(2027, 3, 31);
  private static final Claim.Person WOBBLE =
      new Claim.Person("Testerson", "Wobble", "", LocalDate.of(1980, 2, 29), "F", null);
  private static final Claim.Person CHILD =
      new Claim.Person("Testerson", "Pebble", "", LocalDate.of(2015, 5, 5), "U", null);
  private static final FhirValidator VALIDATOR = validator();

  private static FhirValidator validator() {
    FhirContext context = FhirContext.forR4();
    FhirValidator validator = context.newValidator();
    validator.registerValidatorModule(
        new FhirInstanceValidator(
            new ValidationSupportChain(
                new DefaultProfileValidationSupport(context),
                new CommonCodeSystemsTerminologyService(context),
                new InMemoryTerminologyServerValidationSupport(context))));
    return validator;
  }

  @Test
  void validatesWithHapi() {
    assertThat(faults(write(null))).isEmpty();
    assertThat(faults(write(CHILD))).isEmpty();
  }

  @Test
  void theValidatorSeesAWrongBundle() {
    assertThat(faults(write(null).replace("\"use\":\"preauthorization\",", ""))).isNotEmpty();
  }

  @Test
  void aBundleHasWhatThePayerNeedsToDecide() {
    assertThat(write(CHILD))
        .contains(
            TRACE,
            "\"code\":\"ZZ301\"",
            "\"quantity\":{\"value\":2}",
            "\"start\":\"2027-01-04\",\"end\":\"2027-03-31\"",
            "\"subscriberId\":\"ZZM0000001\"",
            "\"value\":\"9000000056\"",
            "Pebble",
            "Wobble",
            "\"timestamp\":\"2026-12-25T10:15:30Z\"");
  }

  @Test
  void queuedIsPended() {
    assertThat(read(response("\"outcome\":\"queued\"")).state()).isEqualTo(State.PENDED);
  }

  @Test
  void aNumberAndACompleteOutcomeAreAnApproval() {
    AuthorizationFindings found =
        read(response("\"outcome\":\"complete\",\"preAuthRef\":\"ZZA1\""));

    assertThat(found.state()).isEqualTo(State.APPROVED);
    assertThat(found.number()).isEqualTo("ZZA1");
    assertThat(found.lines()).isEmpty();
  }

  @Test
  void eachItemHasItsOwnDecision() {
    AuthorizationFindings found =
        read(
            response(
                """
                "outcome":"complete","disposition":"ZZ CALL",
                "item":[%s,%s]
                """
                    .formatted(
                        item(1, "A6", "ZZA1", 1, "2027-01-04", "2027-02-28"),
                        item(2, "A3", null, null, null, null))));

    assertThat(found.state()).isEqualTo(State.PARTIAL);
    assertThat(found.number()).isEqualTo("ZZA1");
    assertThat(found.texts()).containsExactly("ZZ CALL");
    assertThat(found.lines())
        .containsExactly(
            new Line("ZZ301", 1, FIRST, LocalDate.of(2027, 2, 28)),
            new Line("ZZ302", 0, null, null));
  }

  @Test
  void anApprovalOfEveryItemIsWhole() {
    String items =
        "\"outcome\":\"complete\",\"item\":[%s,%s]"
            .formatted(item(1, "A1", "ZZA1", 2, null, null), item(2, "A1", "ZZA1", 1, null, null));

    assertThat(read(response(items)).state()).isEqualTo(State.APPROVED);
    assertThat(read(response(items.replaceFirst("ZZA1", "ZZA2"))).trouble())
        .isEqualTo(Trouble.TWO_NUMBERS);
  }

  @Test
  void theDaysOfTheWholeAnswerAreKept() {
    String whole = "\"outcome\":\"complete\",\"preAuthRef\":\"ZZA1\",\"preAuthPeriod\":{%s}";

    assertThat(
            read(response(
                    whole.formatted("\"start\":\"2027-01-04\",\"end\":\"2027-03-31T10:00:00Z\"")))
                .whole())
        .isEqualTo(new Period(FIRST, LAST));
    assertThat(read(response(whole.formatted("\"id\":\"a\""))).whole()).isNull();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "\"start\":\"2027-01-04\"",
        "\"start\":\"2027-01-04\",\"end\":\"2027-03\"",
        "\"start\":\"soon\",\"end\":\"2027-03-31\"",
        "\"start\":\"0001-01-01\",\"end\":\"2027-03-31\"",
        "\"start\":\"2027-01-04\",\"end\":\"9999-12-31\"",
        "\"start\":\"soon\",\"end\":\"later\""
      })
  void daysThatCannotBeReadAreUnclear(String days) {
    String whole = "\"outcome\":\"complete\",\"preAuthRef\":\"ZZA1\",\"preAuthPeriod\":{%s}";
    String item =
        item(1, "A1", "ZZA1", 1, "2027-01-04", "2027-03-31")
            .replace("\"start\":\"2027-01-04\",\"end\":\"2027-03-31\"", days);

    assertThat(read(response(whole.formatted(days))).trouble()).isEqualTo(Trouble.UNCLEAR);
    assertThat(read(response("\"outcome\":\"complete\",\"item\":[" + item + "]")).trouble())
        .isEqualTo(Trouble.UNCLEAR);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "\"status\":\"cancelled\",\"outcome\":\"complete\"",
        "\"status\":\"entered-in-error\",\"outcome\":\"complete\"",
        "\"status\":\"active\",\"outcome\":\"error\""
      })
  void anAnswerThatIsNotInForceApprovesNothing(String how) {
    String items =
        ",\"preAuthRef\":\"ZZA1\",\"item\":[" + item(1, "A1", "ZZA1", 2, null, null) + "]";

    assertThat(read(response(how + items)).trouble()).isEqualTo(Trouble.UNCLEAR);
    assertThat(read(response(how + ",\"preAuthRef\":\"ZZA1\"")).trouble())
        .isEqualTo(Trouble.UNCLEAR);
  }

  @Test
  void anErrorKeepsItsText() {
    AuthorizationFindings found =
        FhirBundleTest.read(
            """
            {"resourceType":"OperationOutcome","issue":[
              {"severity":"warning","code":"informational","diagnostics":"no"},
              {"severity":"error","code":"required","diagnostics":"The member is missing"}]}
            """);

    assertThat(found.state()).isEqualTo(State.FAILED);
    assertThat(found.trouble()).isEqualTo(Trouble.REFUSED);
    assertThat(found.reasonCode()).isEqualTo("required");
    assertThat(found.texts()).containsExactly("The member is missing");
    assertThat(
            read(response(
                    """
                        "outcome":"error","error":[{"code":{"coding":[{"code":"72"}],"text":"ZZ"}}]
                        """))
                .trouble())
        .isEqualTo(Trouble.REFUSED);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "null",
        "[]",
        "{",
        "{\"resourceType\":\"Bundle\"}",
        "{\"resourceType\":\"Bundle\",\"entry\":{\"resource\":7}}",
        "{\"resourceType\":\"Patient\"}",
        "{\"resourceType\":\"ClaimResponse\",\"outcome\":\"complete\",\"preAuthRef\":\"ZZA1\"}"
      })
  void whatIsNoAnswerToOurQuestionIsUnclear(String answer) {
    assertThat(read(answer).trouble()).isEqualTo(Trouble.UNCLEAR);
  }

  @ParameterizedTest
  @ValueSource(strings = {"1.5", "-3", "1e99", "\"many\"", "null"})
  void unitsThatAreNoNumberOfUnitsAreUnclear(String units) {
    String item = item(1, "A1", "ZZA1", 7, null, null).replace("\"value\":7", "\"value\":" + units);

    assertThat(read(response("\"outcome\":\"complete\",\"item\":[" + item + "]")).trouble())
        .isEqualTo(Trouble.UNCLEAR);
  }

  @Test
  void aThousandLevelsAreNotRead() {
    String deep = "[".repeat(10_000) + "]".repeat(10_000);

    assertThat(
            read(response("\"outcome\":\"complete\",\"preAuthRef\":\"ZZA1\",\"x\":" + deep))
                .trouble())
        .isEqualTo(Trouble.UNCLEAR);
  }

  private static AuthorizationFindings read(String answer) {
    return AuthorizationFindings.of(
        FhirAuthorization.read(answer.getBytes(UTF_8), write(null).getBytes(UTF_8), TRACE));
  }

  private static String response(String content) {
    return """
        {"resourceType":"Bundle","type":"collection","entry":[{"resource":
          {"resourceType":"ClaimResponse","identifier":[{"value":"%s"}],%s}}]}
        """
        .formatted(TRACE, content);
  }

  static String item(
      int sequence, String action, String number, Integer units, String first, String last) {
    String guide = "http://hl7.org/fhir/us/davinci-pas/StructureDefinition/extension-";
    return """
        {"itemSequence":%d,"extension":[%s%s{"url":"other"}],
         "adjudication":[{"extension":[{"url":"%sreviewAction","extension":[%s
           {"url":"%sreviewActionCode","valueCodeableConcept":{"coding":[{"code":"%s"}]}}]}]}]}
        """
        .formatted(
            sequence,
            units == null
                ? ""
                : """
                  {"url":"%sitemAuthorizedDetail","extension":[
                    {"url":"quantity","valueQuantity":{"value":%d}}]},"""
                    .formatted(guide, units),
            first == null
                ? ""
                : """
                  {"url":"%sitemPreAuthPeriod","valuePeriod":{"start":"%s","end":"%s"}},"""
                    .formatted(guide, first, last),
            guide,
            number == null ? "" : "{\"url\":\"number\",\"valueString\":\"" + number + "\"},",
            guide,
            action);
  }

  private static String write(Claim.Person patient) {
    return new String(
        FhirAuthorization.write(
            new AuthorizationRequest(
                "Quibble Health (DEMO)",
                "ZZPAY01",
                "Quillfeather Family Practice",
                "9000000015",
                new Performer("Demo", "Ada", "9000000056"),
                TRACE,
                "ZZM0000001",
                WOBBLE,
                patient,
                true,
                List.of(
                    new Service("ZZ301", 2, FIRST, LAST), new Service("ZZ302", 1, FIRST, FIRST))),
            0,
            NOW),
        UTF_8);
  }

  private static List<String> faults(String bundle) {
    return VALIDATOR.validateWithResult(bundle).getMessages().stream()
        .filter(one -> one.getSeverity().ordinal() >= ResultSeverityEnum.ERROR.ordinal())
        .map(one -> one.getLocationString() + " " + one.getMessage())
        .toList();
  }
}
