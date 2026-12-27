package io.claimbuoy.edi.adapter.in.web;

import io.claimbuoy.edi.adapter.in.web.generated.AskedPerson;
import io.claimbuoy.edi.adapter.in.web.generated.AuthorizationWords;
import io.claimbuoy.edi.adapter.in.web.generated.EligibilityBenefit;
import io.claimbuoy.edi.adapter.in.web.generated.EligibilityFindings;
import io.claimbuoy.edi.adapter.in.web.generated.EligibilityWish;
import io.claimbuoy.edi.adapter.in.web.generated.EligibilityWords;
import io.claimbuoy.edi.adapter.in.web.generated.InquiriesApi;
import io.claimbuoy.edi.adapter.in.web.generated.StatusFindings;
import io.claimbuoy.edi.adapter.in.web.generated.StatusOfClaim;
import io.claimbuoy.edi.adapter.in.web.generated.StatusWish;
import io.claimbuoy.edi.application.Authorizations;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.Exchange.PartnerRefused;
import io.claimbuoy.edi.application.Inquiries;
import io.claimbuoy.edi.application.Questions.Wish;
import io.claimbuoy.edi.application.StatusInquiries;
import io.claimbuoy.edi.domain.Findings;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Problems;
import io.claimbuoy.x12.Claim;
import io.claimbuoy.x12.EligibilityQuestion;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InquiryController implements InquiriesApi {

  private static final Pattern TRACE = Pattern.compile("[A-Z0-9]{20}");
  private static final String TEXT = "Send a text.";
  private static final String PERSON = "Name the person with the birth date and the sex.";

  private final Inquiries inquiries;
  private final Authorizations authorizations;
  private final StatusInquiries claims;

  InquiryController(Inquiries inquiries, Authorizations authorizations, StatusInquiries claims) {
    this.inquiries = inquiries;
    this.authorizations = authorizations;
    this.claims = claims;
  }

  @Override
  public ResponseEntity<EligibilityFindings> askEligibility(UUID tenant, EligibilityWish wish) {
    try {
      return ResponseEntity.ok(shown(inquiries.ask(wanted(wish))));
    } catch (PartnerAway | PartnerRefused silent) {
      throw silent();
    }
  }

  @Override
  public ResponseEntity<StatusFindings> askClaimStatus(UUID tenant, StatusWish wish) {
    new Faults()
        .unless(wish.getInquiryId() != null, "#/inquiryId", "Name the inquiry.")
        .unless(wish.getClaimId() != null, "#/claimId", "Name the claim.")
        .matches(wish.getTrace(), TRACE, "#/trace", "Send 20 capital letters or digits.")
        .raise();
    try {
      return ResponseEntity.ok(
          shown(claims.ask(wish.getInquiryId(), wish.getClaimId(), wish.getTrace())));
    } catch (PartnerAway | PartnerRefused silent) {
      throw silent();
    }
  }

  private static RuntimeException silent() {
    return Problems.refusal(
        HttpStatus.SERVICE_UNAVAILABLE, "payer-silent", "The payer did not answer in time.");
  }

  private static StatusFindings shown(io.claimbuoy.edi.domain.StatusFindings found) {
    return new StatusFindings(
            StatusFindings.StateEnum.valueOf(found.state().name()),
            found.statuses().stream()
                .map(one -> new StatusOfClaim(one.category(), one.status(), one.entity()))
                .toList())
        .trouble(
            found.trouble() == null
                ? null
                : StatusFindings.TroubleEnum.valueOf(found.trouble().name()))
        .payerClaimNumber(found.payerClaimNumber())
        .date(found.date())
        .paidCents(found.paidCents());
  }

  @Override
  public ResponseEntity<EligibilityWords> getEligibilityWords(UUID id, UUID tenant) {
    Findings.Words words = inquiries.words(id);
    return ResponseEntity.ok(new EligibilityWords(words.memberId(), words.texts()));
  }

  @Override
  public ResponseEntity<AuthorizationWords> getAuthorizationWords(UUID id, UUID tenant) {
    return ResponseEntity.ok(new AuthorizationWords(authorizations.texts(id)));
  }

  private static Wish wanted(EligibilityWish wish) {
    new Faults()
        .unless(wish.getCheckId() != null, "#/checkId", "Name the check.")
        .unless(wish.getPracticeId() != null, "#/practiceId", "Name the practice.")
        .unless(wish.getPayerId() != null, "#/payerId", "Name the payer.")
        .unless(isWhole(wish.getSubscriber()), "#/subscriber", PERSON)
        .unless(wish.getPatient() == null || isWhole(wish.getPatient()), "#/patient", PERSON)
        .unless(wish.getOnDate() != null, "#/onDate", "Name the day.")
        .matches(wish.getTrace(), TRACE, "#/trace", "Send 20 capital letters or digits.")
        .unless(wish.getPayerName() != null, "#/payerName", TEXT)
        .unless(wish.getPayerCode() != null, "#/payerCode", TEXT)
        .unless(wish.getProviderName() != null, "#/providerName", TEXT)
        .unless(wish.getNpi() != null, "#/npi", TEXT)
        .unless(wish.getMemberId() != null, "#/memberId", TEXT)
        .unless(wish.getServiceType() != null, "#/serviceType", TEXT)
        .raise();
    return new Wish(
        wish.getCheckId(),
        wish.getPracticeId(),
        wish.getPayerId(),
        new EligibilityQuestion(
            wish.getPayerName(),
            wish.getPayerCode(),
            wish.getProviderName(),
            wish.getNpi(),
            wish.getTrace(),
            wish.getMemberId(),
            person(wish.getSubscriber()),
            person(wish.getPatient()),
            wish.getServiceType(),
            wish.getOnDate()));
  }

  private static boolean isWhole(AskedPerson person) {
    return person != null
        && person.getFirstName() != null
        && person.getLastName() != null
        && person.getBirthDate() != null
        && person.getSex() != null;
  }

  private static Claim.Person person(AskedPerson person) {
    return person == null
        ? null
        : new Claim.Person(
            person.getLastName(),
            person.getFirstName(),
            "",
            person.getBirthDate(),
            person.getSex().getValue(),
            null);
  }

  private static EligibilityFindings shown(Findings found) {
    return new EligibilityFindings(
            EligibilityFindings.StateEnum.valueOf(found.state().name()),
            found.otherMember(),
            !found.words().texts().isEmpty(),
            found.refusals(),
            found.benefits().stream().map(InquiryController::shown).toList())
        .trouble(
            found.trouble() == null
                ? null
                : EligibilityFindings.TroubleEnum.valueOf(found.trouble().name()))
        .copayCents(found.copayCents())
        .coinsurance(found.coinsurance())
        .deductibleTotalCents(found.deductibleTotalCents())
        .deductibleLeftCents(found.deductibleLeftCents())
        .endedOn(found.endedOn());
  }

  private static EligibilityBenefit shown(Findings.Benefit one) {
    return new EligibilityBenefit(
            one.kind(),
            one.covered(),
            one.serviceTypes(),
            one.period(),
            one.inNetwork(),
            one.procedure())
        .cents(one.cents())
        .share(one.share());
  }
}
