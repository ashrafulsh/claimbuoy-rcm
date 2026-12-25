package io.claimbuoy.payersim.application;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.support.DefaultProfileValidationSupport;
import ca.uhn.fhir.validation.FhirValidator;
import ca.uhn.fhir.validation.ResultSeverityEnum;
import io.claimbuoy.payersim.domain.Asked;
import io.claimbuoy.payersim.domain.Ruling;
import java.time.Instant;
import java.util.List;
import org.hl7.fhir.common.hapi.validation.support.CommonCodeSystemsTerminologyService;
import org.hl7.fhir.common.hapi.validation.support.InMemoryTerminologyServerValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.ValidationSupportChain;
import org.hl7.fhir.common.hapi.validation.validator.FhirInstanceValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class FhirAnswerTest {

  private static final Instant NOW = Instant.parse("2026-12-25T10:15:30.5Z");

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

  public static String question(String trace, String member) {
    return """
        {"resourceType":"Bundle","type":"collection","entry":[
          {"resource":{"resourceType":"Claim","use":"preauthorization",
            "identifier":[{"value":"%s"}],
            "item":[{"sequence":1,"productOrService":{"coding":[{"code":"ZZ301"}]},
              "servicedPeriod":{"start":"2027-01-04","end":"2027-03-31"},
              "quantity":{"value":2}}]}},
          {"resource":{"resourceType":"Coverage","subscriberId":"%s"}}]}
        """
        .formatted(trace, member);
  }

  @ParameterizedTest
  @ValueSource(strings = {"ZZM0000001", "ZZM0000008", "ZZM0000019"})
  void anAnswerIsFhir(String member) {
    assertThat(faults(answer(member))).isEmpty();
  }

  @Test
  void whatWaitsAndWhatIsNotUnderstoodAreFhir() {
    String waits = new String(FhirAnswer.to(asked("ZZM0000013"), Ruling.later(), NOW), UTF_8);

    assertThat(waits).contains("\"outcome\":\"queued\"").doesNotContain("\"item\"");
    assertThat(faults(waits)).isEmpty();
    assertThat(faults(new String(FhirAnswer.notUnderstood(), UTF_8))).isEmpty();
  }

  @Test
  void anAnswerHasTheNumberTheUnitsAndTheDays() {
    assertThat(answer("ZZM0000001"))
        .contains(
            "\"preAuthRef\":\"ZZA7\"",
            "\"code\":\"A1\"",
            "{\"value\":2}",
            "2027-01-04",
            "2027-03-31");
    assertThat(answer("ZZM0000008")).contains("\"code\":\"A6\"", "{\"value\":1}");
    assertThat(answer("ZZM0000019")).contains("\"code\":\"A3\"").doesNotContain("ZZA7");
  }

  @ParameterizedTest
  @ValueSource(strings = {"nothing", "{}", "[]", "null", "{\"entry\":[{}]}"})
  void whatIsNoRequestIsNotUnderstood(String text) {
    assertThat(FhirAnswer.asked(text.getBytes(UTF_8))).isEmpty();
    assertThat(
            FhirAnswer.asked(
                question("T7", "ZZM1").replace("preauthorization", "claim").getBytes(UTF_8)))
        .isEmpty();
  }

  private static Asked asked(String member) {
    return FhirAnswer.asked(question("CB000000000000000007", member).getBytes(UTF_8)).orElseThrow();
  }

  private static String answer(String member) {
    Asked asked = asked(member);
    return new String(FhirAnswer.to(asked, Ruling.on(asked, "ZZA7"), NOW), UTF_8);
  }

  private static List<String> faults(String text) {
    return VALIDATOR.validateWithResult(text).getMessages().stream()
        .filter(one -> one.getSeverity().compareTo(ResultSeverityEnum.ERROR) >= 0)
        .map(one -> one.getLocationString() + " " + one.getMessage())
        .toList();
  }
}
