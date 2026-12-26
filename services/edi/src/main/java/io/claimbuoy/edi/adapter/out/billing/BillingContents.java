package io.claimbuoy.edi.adapter.out.billing;

import io.claimbuoy.edi.application.SubmissionContents;
import io.claimbuoy.edi.domain.LineId;
import io.claimbuoy.x12.Claim;
import io.claimbuoy.x12.Claim.Frequency;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class BillingContents implements SubmissionContents {

  private record Asked(UUID batchId, UUID after) {}

  private record Contents(UUID practiceId, String submitterName, List<Content> items, UUID next) {}

  private record Address(
      String line1, String line2, String city, String state, String postalCode) {}

  private record Biller(String name, String npi, String taxId, Address address) {}

  private enum Relationship {
    SELF,
    SPOUSE,
    CHILD,
    OTHER
  }

  private record Coverage(
      int order,
      Relationship relationship,
      String memberId,
      String filingIndicator,
      String payerCode,
      String payerName) {}

  private record Person(
      String firstName, String lastName, LocalDate birthDate, String sex, Address address) {}

  private record Provider(String lastName, String firstName, String npi, String taxonomy) {}

  private record Line(
      UUID id,
      LocalDate serviceDate,
      String code,
      List<String> modifiers,
      int units,
      long chargeCents,
      List<Integer> pointers) {}

  private record Content(
      UUID submissionId,
      UUID claimId,
      int seq,
      String pcn,
      String frequency,
      String payerClaimNumber,
      Biller biller,
      Coverage coverage,
      Person subscriber,
      Person patient,
      String placeOfService,
      String authorization,
      List<String> diagnoses,
      Provider rendering,
      long totalCents,
      List<Line> lines) {}

  private static final String ORDERS = "PST";

  private final BillingClient billing;

  BillingContents(BillingClient billing) {
    this.billing = billing;
  }

  @Override
  public Part of(UUID batch, UUID after) {
    Contents found =
        billing.post("/internal/v1/submissions/content", new Asked(batch, after), Contents.class);
    return new Part(
        found.practiceId(),
        found.submitterName(),
        found.items().stream()
            .map(
                one ->
                    new Leaving(
                        one.submissionId(), one.claimId(), one.seq(), one.frequency(), claim(one)))
            .toList(),
        found.next());
  }

  private static Claim claim(Content one) {
    Coverage cover = one.coverage();
    return new Claim(
        new Claim.Provider(
            one.biller().name(),
            one.biller().npi(),
            one.biller().taxId(),
            null,
            address(one.biller().address())),
        new Claim.Coverage(
            ORDERS.substring(cover.order() - 1, cover.order()),
            null,
            cover.filingIndicator(),
            cover.memberId(),
            cover.payerName(),
            cover.payerCode()),
        person(one.subscriber()),
        one.patient() == null
            ? null
            : new Claim.Dependent(person(one.patient()), code(cover.relationship())),
        one.pcn(),
        one.totalCents(),
        one.placeOfService(),
        frequency(one.frequency()),
        one.payerClaimNumber(),
        one.authorization(),
        one.diagnoses(),
        new Claim.Rendering(
            one.rendering().lastName(),
            one.rendering().firstName(),
            one.rendering().npi(),
            one.rendering().taxonomy()),
        one.lines().stream().map(BillingContents::line).toList());
  }

  private static Frequency frequency(String code) {
    return switch (code) {
      case "1" -> Frequency.ORIGINAL;
      case "7" -> Frequency.REPLACEMENT;
      case "8" -> Frequency.VOID;
      default -> throw new IllegalArgumentException("not a frequency: " + code);
    };
  }

  private static String code(Relationship relationship) {
    return switch (relationship) {
      case SELF -> "18";
      case SPOUSE -> "01";
      case CHILD -> "19";
      case OTHER -> "G8";
    };
  }

  private static Claim.Person person(Person person) {
    return new Claim.Person(
        person.lastName(),
        person.firstName(),
        "",
        person.birthDate(),
        person.sex(),
        address(person.address()));
  }

  private static Claim.Address address(Address address) {
    return address == null
        ? null
        : new Claim.Address(
            address.line1(),
            address.line2(),
            address.city(),
            address.state(),
            address.postalCode());
  }

  private static Claim.Line line(Line line) {
    return new Claim.Line(
        LineId.of(line.id()),
        line.serviceDate(),
        line.code(),
        line.modifiers(),
        line.chargeCents(),
        line.units(),
        line.pointers());
  }
}
