package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.ActiveState;
import io.claimbuoy.billing.adapter.in.web.generated.AdjustmentMeaning;
import io.claimbuoy.billing.adapter.in.web.generated.AdjustmentRole;
import io.claimbuoy.billing.adapter.in.web.generated.AdjustmentRoleChange;
import io.claimbuoy.billing.adapter.in.web.generated.AdjustmentRolePage;
import io.claimbuoy.billing.adapter.in.web.generated.AppealBasis;
import io.claimbuoy.billing.adapter.in.web.generated.AppealLevel;
import io.claimbuoy.billing.adapter.in.web.generated.CorrectedClaimPolicy;
import io.claimbuoy.billing.adapter.in.web.generated.FilingUnit;
import io.claimbuoy.billing.adapter.in.web.generated.NewAdjustmentRole;
import io.claimbuoy.billing.adapter.in.web.generated.NewPayer;
import io.claimbuoy.billing.adapter.in.web.generated.NewProvider;
import io.claimbuoy.billing.adapter.in.web.generated.Payer;
import io.claimbuoy.billing.adapter.in.web.generated.PayerChange;
import io.claimbuoy.billing.adapter.in.web.generated.PayerKind;
import io.claimbuoy.billing.adapter.in.web.generated.PayerPage;
import io.claimbuoy.billing.adapter.in.web.generated.PayerRule;
import io.claimbuoy.billing.adapter.in.web.generated.PayerRuleList;
import io.claimbuoy.billing.adapter.in.web.generated.PayerRuleTerms;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthRoute;
import io.claimbuoy.billing.adapter.in.web.generated.Provider;
import io.claimbuoy.billing.adapter.in.web.generated.ProviderChange;
import io.claimbuoy.billing.adapter.in.web.generated.ProviderPage;
import io.claimbuoy.billing.adapter.in.web.generated.ReferenceApi;
import io.claimbuoy.billing.adapter.in.web.generated.SecondaryFilingBasis;
import io.claimbuoy.billing.application.AdjustmentRoles;
import io.claimbuoy.billing.application.Payers;
import io.claimbuoy.billing.application.Payers.Details;
import io.claimbuoy.billing.application.Providers;
import io.claimbuoy.billing.domain.AdjustmentGroup;
import io.claimbuoy.billing.domain.AdjustmentRole.Mapping;
import io.claimbuoy.billing.domain.PayerRule.Patience;
import io.claimbuoy.billing.domain.PayerRule.Terms;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Page;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ReferenceController implements ReferenceApi {

  private final Providers providers;
  private final Payers payers;
  private final AdjustmentRoles roles;

  ReferenceController(Providers providers, Payers payers, AdjustmentRoles roles) {
    this.providers = providers;
    this.payers = payers;
    this.roles = roles;
  }

  @Override
  public ResponseEntity<ProviderPage> listProviders(
      Integer limit, String cursor, UUID practiceId, String q) {
    Page<io.claimbuoy.billing.domain.Provider> page = providers.page(practiceId, q, cursor, limit);
    return ResponseEntity.ok(
        new ProviderPage(page.items().stream().map(ReferenceController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<Provider> addProvider(String idempotencyKey, NewProvider wanted) {
    return answer(
        HttpStatus.CREATED,
        providers.add(
            wanted.getPracticeId(),
            wanted.getNpi(),
            wanted.getFirstName(),
            wanted.getLastName(),
            wanted.getTaxonomy()));
  }

  @Override
  public ResponseEntity<Provider> getProvider(UUID id) {
    return answer(HttpStatus.OK, providers.get(id));
  }

  @Override
  public ResponseEntity<Provider> changeProvider(UUID id, ProviderChange wanted, String ifMatch) {
    return answer(
        HttpStatus.OK,
        providers.change(
            id,
            ifMatch,
            wanted.getFirstName(),
            wanted.getLastName(),
            wanted.getTaxonomy(),
            same(io.claimbuoy.billing.domain.Provider.Status.class, wanted.getStatus())));
  }

  @Override
  public ResponseEntity<PayerPage> listPayers(Integer limit, String cursor, String q) {
    Page<io.claimbuoy.billing.domain.Payer> page = payers.page(q, cursor, limit);
    return ResponseEntity.ok(
        new PayerPage(page.items().stream().map(ReferenceController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<Payer> addPayer(String idempotencyKey, NewPayer wanted) {
    return answer(
        HttpStatus.CREATED,
        payers.add(
            wanted.getElectronicId(),
            new Details(
                wanted.getName(),
                same(io.claimbuoy.billing.domain.Payer.Kind.class, wanted.getKind()),
                wanted.getClaimFilingIndicator(),
                Boolean.TRUE.equals(wanted.getSupportsAttachments()),
                null)));
  }

  @Override
  public ResponseEntity<Payer> getPayer(UUID id) {
    return answer(HttpStatus.OK, payers.get(id));
  }

  @Override
  public ResponseEntity<Payer> changePayer(UUID id, PayerChange wanted, String ifMatch) {
    return answer(
        HttpStatus.OK,
        payers.change(
            id,
            ifMatch,
            new Details(
                wanted.getName(),
                same(io.claimbuoy.billing.domain.Payer.Kind.class, wanted.getKind()),
                wanted.getClaimFilingIndicator(),
                Boolean.TRUE.equals(wanted.getSupportsAttachments()),
                same(io.claimbuoy.billing.domain.Payer.Status.class, wanted.getStatus()))));
  }

  @Override
  public ResponseEntity<PayerRuleList> listPayerRules(UUID id, LocalDate on) {
    return ResponseEntity.ok(
        new PayerRuleList(payers.rules(id, on).stream().map(ReferenceController::shown).toList()));
  }

  @Override
  public ResponseEntity<PayerRule> addPayerRule(
      UUID id, String idempotencyKey, PayerRuleTerms wanted, String ifMatch) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            shown(
                payers.addRule(
                    id, ifMatch, wanted.getFirstDay(), wanted.getLastDay(), terms(wanted))));
  }

  @Override
  public ResponseEntity<PayerRule> changePayerRule(
      UUID id, UUID ruleId, PayerRuleTerms wanted, String ifMatch) {
    return ResponseEntity.ok(
        shown(
            payers.changeRule(
                id, ruleId, ifMatch, wanted.getFirstDay(), wanted.getLastDay(), terms(wanted))));
  }

  @Override
  public ResponseEntity<AdjustmentRolePage> listAdjustmentRoles(Integer limit, String cursor) {
    Page<Mapping> page = roles.page(cursor, limit);
    return ResponseEntity.ok(
        new AdjustmentRolePage(page.items().stream().map(ReferenceController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<AdjustmentRole> addAdjustmentRole(
      String idempotencyKey, NewAdjustmentRole wanted) {
    return answer(
        HttpStatus.CREATED,
        roles.add(
            wanted.getPayerId(),
            same(AdjustmentGroup.class, wanted.getGroup()),
            wanted.getReasonCode(),
            same(io.claimbuoy.billing.domain.AdjustmentRole.class, wanted.getRole())));
  }

  @Override
  public ResponseEntity<AdjustmentRole> changeAdjustmentRole(
      UUID id, AdjustmentRoleChange wanted, String ifMatch) {
    return answer(
        HttpStatus.OK,
        roles.change(
            id, ifMatch, same(io.claimbuoy.billing.domain.AdjustmentRole.class, wanted.getRole())));
  }

  private static ResponseEntity<Provider> answer(
      HttpStatus status, io.claimbuoy.billing.domain.Provider provider) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(provider.version()))
        .body(shown(provider));
  }

  private static ResponseEntity<Payer> answer(
      HttpStatus status, io.claimbuoy.billing.domain.Payer payer) {
    return ResponseEntity.status(status).eTag(EntityTags.of(payer.version())).body(shown(payer));
  }

  private static ResponseEntity<AdjustmentRole> answer(HttpStatus status, Mapping mapping) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(mapping.version()))
        .body(shown(mapping));
  }

  private static Provider shown(io.claimbuoy.billing.domain.Provider provider) {
    return new Provider(
            provider.id(),
            provider.practiceId(),
            provider.npi(),
            provider.firstName(),
            provider.lastName(),
            same(ActiveState.class, provider.status()),
            provider.version())
        .taxonomy(provider.taxonomy());
  }

  private static Payer shown(io.claimbuoy.billing.domain.Payer payer) {
    return new Payer(
        payer.id(),
        payer.electronicId(),
        payer.name(),
        same(PayerKind.class, payer.kind()),
        payer.claimFilingIndicator(),
        payer.supportsAttachments(),
        same(ActiveState.class, payer.status()),
        payer.version());
  }

  private static AdjustmentRole shown(Mapping mapping) {
    return new AdjustmentRole(
            mapping.id(),
            same(
                io.claimbuoy.billing.adapter.in.web.generated.AdjustmentGroup.class,
                mapping.group()),
            mapping.reasonCode(),
            same(AdjustmentMeaning.class, mapping.role()),
            mapping.version())
        .payerId(mapping.payerId())
        .payerName(mapping.payerName());
  }

  private static PayerRule shown(io.claimbuoy.billing.domain.PayerRule rule) {
    Terms terms = rule.terms();
    return new PayerRule(
            rule.id(),
            rule.effective().first(),
            same(FilingUnit.class, terms.filingUnit()),
            terms.filingValue(),
            same(SecondaryFilingBasis.class, terms.secondaryFilingBasis()),
            CorrectedClaimPolicy.fromValue(terms.correctedClaimPolicy().name()),
            terms.correctedFilingDays(),
            PriorAuthRoute.fromValue(terms.authorizations().route().name()),
            terms.authorizations().requiredFor(),
            terms.appealLevels().stream()
                .map(level -> new AppealLevel(level.days(), same(AppealBasis.class, level.basis())))
                .toList(),
            terms.noticePresumedDays(),
            terms.patience().fileAnswerHours(),
            terms.patience().claimAnswerDays(),
            terms.patience().decisionDays(),
            terms.omitsPatientShareInReversal())
        .lastDay(rule.effective().last())
        .authUrgentHours(terms.authorizations().urgentHours())
        .authStandardDays(terms.authorizations().standardDays())
        .overpaymentDays(terms.overpaymentDays());
  }

  private static Terms terms(PayerRuleTerms wanted) {
    List<AppealLevel> levels = wanted.getAppealLevels();
    return new Terms(
        same(io.claimbuoy.billing.domain.PayerRule.FilingUnit.class, wanted.getFilingUnit()),
        number(wanted.getFilingValue()),
        same(
            io.claimbuoy.billing.domain.PayerRule.SecondaryFilingBasis.class,
            wanted.getSecondaryFilingBasis()),
        wanted.getCorrectedClaimPolicy() == null
            ? null
            : io.claimbuoy.billing.domain.PayerRule.CorrectedClaimPolicy.valueOf(
                wanted.getCorrectedClaimPolicy().getValue()),
        number(wanted.getCorrectedFilingDays()),
        new io.claimbuoy.billing.domain.PayerRule.Authorizations(
            wanted.getPriorAuthRoute() == null
                ? null
                : io.claimbuoy.billing.domain.PayerRule.PriorAuthRoute.valueOf(
                    wanted.getPriorAuthRoute().getValue()),
            Optional.ofNullable(wanted.getAuthRequiredFor()).orElseGet(List::of).stream()
                .map(mask -> mask == null ? "" : mask)
                .toList(),
            wanted.getAuthUrgentHours(),
            wanted.getAuthStandardDays()),
        levels == null ? List.of() : levels.stream().map(ReferenceController::level).toList(),
        number(wanted.getNoticePresumedDays()),
        wanted.getOverpaymentDays(),
        Boolean.TRUE.equals(wanted.getOmitsPatientShareInReversal()),
        new Patience(
            Optional.ofNullable(wanted.getFileAnswerHours())
                .orElse(Patience.USUAL.fileAnswerHours()),
            Optional.ofNullable(wanted.getClaimAnswerDays())
                .orElse(Patience.USUAL.claimAnswerDays()),
            Optional.ofNullable(wanted.getDecisionDays()).orElse(Patience.USUAL.decisionDays())));
  }

  private static io.claimbuoy.billing.domain.PayerRule.AppealLevel level(AppealLevel wanted) {
    return wanted == null
        ? new io.claimbuoy.billing.domain.PayerRule.AppealLevel(-1, null)
        : new io.claimbuoy.billing.domain.PayerRule.AppealLevel(
            number(wanted.getDays()),
            same(io.claimbuoy.billing.domain.PayerRule.AppealBasis.class, wanted.getBasis()));
  }

  private static int number(Integer wanted) {
    return wanted == null ? -1 : wanted;
  }

  private static <E extends Enum<E>> E same(Class<E> type, Enum<?> other) {
    return other == null ? null : Enum.valueOf(type, other.name());
  }
}
