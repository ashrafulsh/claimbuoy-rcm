package io.claimbuoy.edi.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.claimbuoy.edi.domain.AuthorizationFindings;
import io.claimbuoy.edi.domain.AuthorizationFindings.Line;
import io.claimbuoy.edi.domain.AuthorizationFindings.Said;
import io.claimbuoy.edi.domain.AuthorizationFindings.Service;
import io.claimbuoy.x12.AuthorizationRequest;
import io.claimbuoy.x12.Claim;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class FhirAuthorization {

  static final String TRACE = "https://claimbuoy.example/fhir/authorization-trace";
  private static final String PAYER = "https://claimbuoy.example/fhir/payer";
  private static final String NPI = "http://hl7.org/fhir/sid/us-npi";
  private static final String TERMS = "http://terminology.hl7.org/CodeSystem/";
  private static final String GUIDE =
      "http://hl7.org/fhir/us/davinci-pas/StructureDefinition/extension-";
  private static final int DEEPEST = 50;
  private static final int LONGEST_TEXT = 20_000;
  private static final int LONGEST_NUMBER = 40;
  private static final int LONGEST_SHOWN = 1_000;
  private static final int NO_UNITS = -1;
  private static final Set<String> NOT_IN_FORCE = Set.of("cancelled", "draft", "entered-in-error");

  private static final JsonMapper JSON =
      JsonMapper.builder(
              JsonFactory.builder()
                  .streamReadConstraints(
                      StreamReadConstraints.builder()
                          .maxNestingDepth(DEEPEST)
                          .maxStringLength(LONGEST_TEXT)
                          .maxNumberLength(LONGEST_NUMBER)
                          .build())
                  .build())
          .changeDefaultPropertyInclusion(
              all ->
                  all.withValueInclusion(
                      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY))
          .build();

  private record Coding(String system, String code) {}

  private record Concept(List<Coding> coding) {
    static Concept of(String system, String code) {
      return new Concept(List.of(new Coding(system, code)));
    }
  }

  private record Identifier(String system, String value) {}

  private record Reference(String reference) {}

  private record Period(LocalDate start, LocalDate end) {}

  private record Quantity(int value) {}

  private record Name(String family, List<String> given) {}

  private record Bundle(
      String resourceType,
      Identifier identifier,
      String type,
      Instant timestamp,
      List<Entry> entry) {}

  private record Entry(String fullUrl, Object resource) {}

  private record Organization(
      String resourceType, List<Identifier> identifier, boolean active, String name) {}

  private record Patient(
      String resourceType,
      List<Identifier> identifier,
      List<Name> name,
      String gender,
      LocalDate birthDate) {}

  private record Practitioner(String resourceType, List<Identifier> identifier, List<Name> name) {}

  private record Coverage(
      String resourceType,
      String status,
      Reference subscriber,
      String subscriberId,
      Reference beneficiary,
      List<Reference> payor) {}

  private record Insurance(int sequence, boolean focal, Reference coverage) {}

  private record CareTeam(int sequence, Reference provider) {}

  private record Item(
      int sequence,
      List<Integer> careTeamSequence,
      Concept productOrService,
      Period servicedPeriod,
      Quantity quantity) {}

  private record ClaimResource(
      String resourceType,
      List<Identifier> identifier,
      String status,
      Concept type,
      String use,
      Reference patient,
      Instant created,
      Reference insurer,
      Reference provider,
      Concept priority,
      List<CareTeam> careTeam,
      List<Insurance> insurance,
      List<Item> item) {}

  private FhirAuthorization() {}

  static byte[] write(AuthorizationRequest request, int round, Instant now) {
    Instant at = now.truncatedTo(ChronoUnit.SECONDS);
    String claim = address(request, "claim");
    String payer = address(request, "payer");
    String provider = address(request, "provider");
    String performer = address(request, "performer");
    String subscriber = address(request, "subscriber");
    String patient = request.patient() == null ? subscriber : address(request, "patient");
    String coverage = address(request, "coverage");
    List<Entry> entries = new ArrayList<>();
    entries.add(
        new Entry(
            claim,
            new ClaimResource(
                "Claim",
                List.of(new Identifier(TRACE, request.trace())),
                "active",
                Concept.of(TERMS + "claim-type", "professional"),
                "preauthorization",
                new Reference(patient),
                at,
                new Reference(payer),
                new Reference(provider),
                Concept.of(TERMS + "processpriority", request.urgent() ? "stat" : "normal"),
                List.of(new CareTeam(1, new Reference(performer))),
                List.of(new Insurance(1, true, new Reference(coverage))),
                IntStream.range(0, request.services().size())
                    .mapToObj(place -> item(place + 1, request.services().get(place)))
                    .toList())));
    entries.add(
        new Entry(
            payer,
            new Organization(
                "Organization",
                List.of(new Identifier(PAYER, request.payerId())),
                true,
                request.payerName())));
    entries.add(
        new Entry(
            provider,
            new Organization(
                "Organization",
                List.of(new Identifier(NPI, request.npi())),
                true,
                request.providerName())));
    entries.add(
        new Entry(
            performer,
            new Practitioner(
                "Practitioner",
                List.of(new Identifier(NPI, request.performer().npi())),
                List.of(name(request.performer().lastName(), request.performer().firstName())))));
    entries.add(new Entry(subscriber, person(request.subscriber())));
    if (request.patient() != null) {
      entries.add(new Entry(patient, person(request.patient())));
    }
    entries.add(
        new Entry(
            coverage,
            new Coverage(
                "Coverage",
                "active",
                new Reference(subscriber),
                request.memberId(),
                new Reference(patient),
                List.of(new Reference(payer)))));
    return JSON.writeValueAsBytes(
        new Bundle(
            "Bundle",
            new Identifier(TRACE, request.trace() + "-" + round),
            "collection",
            at,
            entries));
  }

  private static Item item(int sequence, AuthorizationRequest.Service service) {
    return new Item(
        sequence,
        List.of(1),
        Concept.of(null, service.code()),
        new Period(service.from(), service.to()),
        new Quantity(service.units()));
  }

  private static Patient person(Claim.Person person) {
    return new Patient(
        "Patient",
        List.of(),
        List.of(name(person.lastName(), person.firstName())),
        switch (person.sex()) {
          case "F" -> "female";
          case "M" -> "male";
          default -> "unknown";
        },
        person.birthDate());
  }

  private static Name name(String last, String first) {
    return new Name(last, first.isEmpty() ? List.of() : List.of(first));
  }

  private static String address(AuthorizationRequest request, String part) {
    return "urn:uuid:" + UUID.nameUUIDFromBytes((request.trace() + part).getBytes(UTF_8));
  }

  static Said read(byte[] answer, byte[] question, String trace) {
    JsonNode told;
    try {
      told = JSON.readTree(answer);
    } catch (JacksonException unreadable) {
      return Said.nothing();
    }
    List<JsonNode> resources =
        told.path("resourceType").asString("").equals("Bundle")
            ? told.path("entry").valueStream().map(entry -> entry.path("resource")).toList()
            : List.of(told);
    List<JsonNode> ours =
        of(resources, "ClaimResponse")
            .filter(
                one ->
                    one.path("identifier")
                        .valueStream()
                        .anyMatch(known -> text(known, "value").equals(trace)))
            .toList();
    if (ours.isEmpty()) {
      return refused(of(resources, "OperationOutcome").toList());
    }
    return ours.size() > 1 ? Said.nothing() : said(ours.getFirst(), codes(question));
  }

  private static Stream<JsonNode> of(List<JsonNode> resources, String type) {
    return resources.stream().filter(one -> text(one, "resourceType").equals(type));
  }

  private static Said refused(List<JsonNode> outcomes) {
    List<JsonNode> issues =
        outcomes.stream()
            .flatMap(one -> one.path("issue").valueStream())
            .filter(issue -> List.of("error", "fatal").contains(text(issue, "severity")))
            .toList();
    return new Said(
        null,
        List.of(),
        List.of(),
        List.of(),
        issues.stream().map(issue -> text(issue, "code")).toList(),
        texts(
            issues.stream()
                .flatMap(
                    issue ->
                        Stream.of(
                            text(issue, "diagnostics"), text(issue.path("details"), "text")))),
        null);
  }

  private static List<String> codes(byte[] question) {
    return JSON.readTree(question)
        .path("entry")
        .path(0)
        .path("resource")
        .path("item")
        .valueStream()
        .map(item -> text(item.path("productOrService").path("coding").path(0), "code"))
        .toList();
  }

  private static Said said(JsonNode response, List<String> asked) {
    List<JsonNode> items = response.path("item").valueStream().toList();
    List<Service> services = items.stream().map(item -> service(item, asked)).toList();
    List<JsonNode> actions = items.stream().map(FhirAuthorization::action).toList();
    String number = text(response, "preAuthRef");
    boolean counts =
        !NOT_IN_FORCE.contains(text(response, "status"))
            && !text(response, "outcome").equals("error");
    return new Said(
        counts ? whole(text(response, "outcome"), !number.isEmpty(), services, asked) : null,
        Stream.concat(Stream.of(number), actions.stream().map(one -> value(one, "number")))
            .filter(Predicate.not(String::isBlank))
            .toList(),
        actions.stream()
            .map(one -> code(extension(one, "reasonCode").path("valueCodeableConcept")))
            .filter(Predicate.not(String::isEmpty))
            .toList(),
        counts ? services : List.of(),
        response.path("error").valueStream().map(error -> code(error.path("code"))).toList(),
        texts(
            Stream.concat(
                Stream.concat(
                    Stream.of(text(response, "disposition")),
                    response.path("processNote").valueStream().map(note -> text(note, "text"))),
                response
                    .path("error")
                    .valueStream()
                    .map(error -> text(error.path("code"), "text")))),
        period(response.path("preAuthPeriod")));
  }

  private static String whole(
      String outcome, boolean hasNumber, List<Service> services, List<String> asked) {
    if (outcome.equals("queued")) {
      return AuthorizationFindings.PENDED;
    }
    boolean spokeOfEach =
        services.stream().map(one -> one.line().code()).toList().containsAll(asked)
            && services.stream()
                .allMatch(one -> AuthorizationFindings.IN_FULL.equals(one.action()));
    boolean onlyOfTheWhole =
        services.stream().map(Service::action).allMatch(Objects::isNull)
            && outcome.equals("complete")
            && hasNumber;
    return spokeOfEach || onlyOfTheWhole ? AuthorizationFindings.IN_FULL : null;
  }

  private static Service service(JsonNode item, List<String> asked) {
    int sequence = item.path("itemSequence").asInt(0);
    JsonNode detail = extension(item, GUIDE + "itemAuthorizedDetail");
    JsonNode quantity = extension(detail, "quantity").path("valueQuantity").path("value");
    JsonNode period = extension(item, GUIDE + "itemPreAuthPeriod").path("valuePeriod");
    AuthorizationFindings.Period days = period(period);
    String action =
        code(extension(action(item), GUIDE + "reviewActionCode").path("valueCodeableConcept"));
    return new Service(
        new Line(
            sequence >= 1 && sequence <= asked.size() ? asked.get(sequence - 1) : "",
            quantity.isMissingNode() ? null : units(quantity),
            days == null ? null : days.first(),
            days == null ? null : days.last()),
        action.isEmpty() ? null : action);
  }

  private static Integer units(JsonNode quantity) {
    try {
      return quantity.asDecimal(BigDecimal.valueOf(NO_UNITS)).intValueExact();
    } catch (ArithmeticException notWhole) {
      return NO_UNITS;
    }
  }

  private static AuthorizationFindings.Period period(JsonNode period) {
    LocalDate first = day(period, "start");
    LocalDate last = day(period, "end");
    if (first == null && last == null) {
      return null;
    }
    return new AuthorizationFindings.Period(
        Objects.requireNonNullElse(first, LocalDate.MIN),
        Objects.requireNonNullElse(last, LocalDate.MIN));
  }

  private static LocalDate day(JsonNode period, String part) {
    String text = text(period, part);
    if (text.isEmpty()) {
      return null;
    }
    try {
      return LocalDate.parse(text.substring(0, Math.min(10, text.length())));
    } catch (DateTimeParseException wrong) {
      return LocalDate.MIN;
    }
  }

  private static JsonNode action(JsonNode item) {
    return item.path("adjudication")
        .valueStream()
        .map(one -> extension(one, GUIDE + "reviewAction"))
        .filter(Predicate.not(JsonNode::isMissingNode))
        .findFirst()
        .orElse(item.path("none"));
  }

  private static JsonNode extension(JsonNode of, String url) {
    return of.path("extension")
        .valueStream()
        .filter(one -> text(one, "url").equals(url))
        .findFirst()
        .orElse(of.path("none"));
  }

  private static String value(JsonNode of, String url) {
    return text(extension(of, url), "valueString");
  }

  private static String code(JsonNode concept) {
    return text(concept.path("coding").path(0), "code");
  }

  private static String text(JsonNode of, String part) {
    return of.path(part).asString("");
  }

  private static List<String> texts(Stream<String> all) {
    return all.filter(Predicate.not(String::isBlank))
        .map(one -> one.length() > LONGEST_SHOWN ? one.substring(0, LONGEST_SHOWN) : one)
        .distinct()
        .toList();
  }
}
