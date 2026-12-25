package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PartnerContractTest {

  private static final String STANDING =
      """
      {"state":"RECEIVED","receipt":{"receipt":"01943000-0000-7000-8000-000000000001",
       "name":"claims.x12","controlNumber":7,"sha256":"%s",
       "receivedAt":"2026-12-24T10:00:00Z"}}
      """
          .formatted("a".repeat(64));

  @ParameterizedTest
  @CsvSource({
    "PUT,/in/claims.x12,true",
    "GET,/in/status?isa=7,true",
    "get,/out,true",
    "GET,/out/a1,true",
    "POST,/fhir/Claim/$submit,true",
    "POST,/fhir/Claim/submit,false",
    "POST,/out/a1/confirm,true",
    "DELETE,/out/a1,false",
    "GET,/out/a1/b2,false",
    "GET,/other,false"
  })
  void onlyTheCallsWrittenDownAreKnown(String method, String path, boolean known) {
    assertThat(PartnerContract.has(method, path)).isEqualTo(known);
  }

  @Test
  void anAnswerAsWrittenDownHasNoFault() {
    assertThat(PartnerContract.faults("Standing", STANDING)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "RECEIVED,GONE",
    "state,other",
    "aaaa,zzzz",
    "2026-12-24T10:00:00Z,yesterday",
    "01943000-0000-7000-8000-000000000001,one"
  })
  void everyDepartureIsFound(String text, String other) {
    assertThat(PartnerContract.faults("Standing", STANDING.replace(text, other))).isNotEmpty();
  }
}
