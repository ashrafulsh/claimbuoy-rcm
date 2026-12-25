package io.claimbuoy.payersim.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.claimbuoy.payersim.domain.Asked;
import io.claimbuoy.payersim.domain.Ruling;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class FhirAnswer {

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final String GUIDE =
      "http://hl7.org/fhir/us/davinci-pas/StructureDefinition/extension-";
  private static final String TERMS = "http://terminology.hl7.org/CodeSystem/";
  private static final String TRACE = "https://claimbuoy.example/fhir/authorization-trace";
  private static final String REVIEW = "https://codesystem.x12.org/005010/306";

  private FhirAnswer() {}

  static Optional<Asked> asked(byte[] body) {
    try {
      List<JsonNode> resources =
          JSON.readTree(body)
              .path("entry")
              .valueStream()
              .map(entry -> entry.path("resource"))
              .toList();
      JsonNode claim = only(resources, "Claim");
      Asked asked =
          new Asked(
              claim.path("identifier").path(0).path("value").asString(""),
              only(resources, "Coverage").path("subscriberId").asString(""),
              claim.path("item").valueStream().map(FhirAnswer::service).toList());
      boolean isRequest = claim.path("use").asString("").equals("preauthorization");
      return isRequest && asked.isWhole() ? Optional.of(asked) : Optional.empty();
    } catch (JacksonException | DateTimeException broken) {
      return Optional.empty();
    }
  }

  private static JsonNode only(List<JsonNode> resources, String type) {
    return resources.stream()
        .filter(one -> one.path("resourceType").asString("").equals(type))
        .findFirst()
        .orElseGet(JSON::createObjectNode);
  }

  private static Asked.Service service(JsonNode item) {
    JsonNode period = item.path("servicedPeriod");
    return new Asked.Service(
        item.path("productOrService").path("coding").path(0).path("code").asString(""),
        item.path("quantity").path("value").asInt(0),
        LocalDate.parse(period.path("start").asString("")),
        LocalDate.parse(period.path("end").asString("")));
  }

  static byte[] notUnderstood() {
    return JSON.writeValueAsBytes(
        Map.of(
            "resourceType",
            "OperationOutcome",
            "issue",
            List.of(
                Map.of(
                    "severity",
                    "error",
                    "code",
                    "invalid",
                    "diagnostics",
                    "This is not a request for an authorization."))));
  }

  static byte[] to(Asked asked, Ruling ruling, Instant now) {
    String at = now.truncatedTo(ChronoUnit.SECONDS).toString();
    boolean waits = ruling.state() == Ruling.State.PENDED;
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("resourceType", "ClaimResponse");
    response.put("identifier", List.of(Map.of("system", TRACE, "value", asked.trace())));
    response.put("status", "active");
    response.put("type", concept(TERMS + "claim-type", "professional"));
    response.put("use", "preauthorization");
    response.put("patient", Map.of("display", "The patient of the request"));
    response.put("created", at);
    response.put("insurer", Map.of("display", "Payer simulator"));
    response.put("outcome", waits ? "queued" : "complete");
    if (!ruling.number().isEmpty()) {
      response.put("preAuthRef", ruling.number());
    }
    if (!waits) {
      response.put(
          "item",
          IntStream.range(0, asked.services().size())
              .mapToObj(place -> item(place, asked.services().get(place), ruling))
              .toList());
    }
    return JSON.writeValueAsBytes(
        Map.of(
            "resourceType",
            "Bundle",
            "type",
            "collection",
            "timestamp",
            at,
            "entry",
            List.of(
                Map.of(
                    "fullUrl",
                    "urn:uuid:" + UUID.nameUUIDFromBytes(asked.trace().getBytes(UTF_8)),
                    "resource",
                    response))));
  }

  private static Map<String, Object> item(int place, Asked.Service service, Ruling ruling) {
    int given = ruling.units().get(place);
    String action = given == 0 ? "A3" : given < service.units() ? "A6" : "A1";
    List<Object> review = new ArrayList<>();
    review.add(
        Map.of("url", GUIDE + "reviewActionCode", "valueCodeableConcept", concept(REVIEW, action)));
    if (given > 0) {
      review.add(Map.of("url", "number", "valueString", ruling.number()));
    }
    Map<String, Object> item = new LinkedHashMap<>();
    if (given > 0) {
      item.put(
          "extension",
          List.of(
              Map.of(
                  "url",
                  GUIDE + "itemPreAuthPeriod",
                  "valuePeriod",
                  Map.of("start", service.first().toString(), "end", service.last().toString())),
              Map.of(
                  "url",
                  GUIDE + "itemAuthorizedDetail",
                  "extension",
                  List.of(Map.of("url", "quantity", "valueQuantity", Map.of("value", given))))));
    }
    item.put("itemSequence", place + 1);
    item.put(
        "adjudication",
        List.of(
            Map.of(
                "extension",
                List.of(Map.of("url", GUIDE + "reviewAction", "extension", review)),
                "category",
                concept(TERMS + "adjudication", "submitted"))));
    return item;
  }

  private static Map<String, Object> concept(String system, String code) {
    return Map.of("coding", List.of(Map.of("system", system, "code", code)));
  }
}
