package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.KeptRule;
import io.claimbuoy.billing.adapter.in.web.generated.Rule;
import io.claimbuoy.billing.adapter.in.web.generated.RuleField;
import io.claimbuoy.billing.adapter.in.web.generated.RuleFields;
import io.claimbuoy.billing.adapter.in.web.generated.RuleSet;
import io.claimbuoy.billing.adapter.in.web.generated.RuleSetHead;
import io.claimbuoy.billing.adapter.in.web.generated.RuleSetPage;
import io.claimbuoy.billing.adapter.in.web.generated.RuleSetPublishing;
import io.claimbuoy.billing.adapter.in.web.generated.RuleSetSource;
import io.claimbuoy.billing.adapter.in.web.generated.RuleSetState;
import io.claimbuoy.billing.adapter.in.web.generated.RuleTest;
import io.claimbuoy.billing.adapter.in.web.generated.RuleTestResult;
import io.claimbuoy.billing.adapter.in.web.generated.RuleTestVisit;
import io.claimbuoy.billing.adapter.in.web.generated.RulesApi;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubSeverity;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubTarget;
import io.claimbuoy.billing.application.RuleSetStore.Head;
import io.claimbuoy.billing.application.RuleSetStore.TestRun;
import io.claimbuoy.billing.application.RuleSetStore.Visit;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.billing.application.RuleSets.Detail;
import io.claimbuoy.billing.domain.scrub.Field;
import io.claimbuoy.billing.domain.scrub.ScrubRule;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RuleController implements RulesApi {

  private static final String NO_GAPS = "Send a list without empty places.";

  private final RuleSets sets;

  RuleController(RuleSets sets) {
    this.sets = sets;
  }

  @Override
  public ResponseEntity<RuleSetPage> listRuleSets(Integer limit, String cursor) {
    Page<Head> page = sets.page(cursor, limit);
    return ResponseEntity.ok(
        new RuleSetPage(page.items().stream().map(RuleController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<RuleSet> copyRuleSet(String idempotencyKey, RuleSetSource source) {
    new Faults()
        .unless(source.getFromId() != null, "#/fromId", "Choose the version to start from.")
        .raise();
    return shown(HttpStatus.CREATED, sets.copy(source.getFromId()));
  }

  @Override
  public ResponseEntity<RuleFields> listRuleFields() {
    return ResponseEntity.ok(
        new RuleFields(
            Arrays.stream(Field.values())
                .map(
                    field ->
                        new RuleField(
                            field.text(),
                            RuleField.ListEnum.valueOf(field.where().name()),
                            RuleField.TypeEnum.valueOf(field.type().name()),
                            field.choices()))
                .toList()));
  }

  @Override
  public ResponseEntity<RuleSet> getRuleSet(UUID id) {
    return shown(HttpStatus.OK, sets.get(id));
  }

  @Override
  public ResponseEntity<RuleSet> addRule(
      UUID id, String idempotencyKey, Rule rule, String ifMatch) {
    return shown(HttpStatus.CREATED, sets.add(id, ifMatch, wanted(rule)));
  }

  @Override
  public ResponseEntity<RuleSet> changeRule(UUID id, UUID ruleId, Rule rule, String ifMatch) {
    return shown(HttpStatus.OK, sets.change(id, ruleId, ifMatch, wanted(rule)));
  }

  @Override
  public ResponseEntity<RuleSet> removeRule(UUID id, UUID ruleId, String ifMatch) {
    return shown(HttpStatus.OK, sets.remove(id, ruleId, ifMatch));
  }

  @Override
  public ResponseEntity<RuleTest> testRules(UUID id, String idempotencyKey, String ifMatch) {
    return ResponseEntity.accepted().body(shown(sets.beginTest(id, ifMatch), Map.of()));
  }

  @Override
  public ResponseEntity<RuleTest> getRuleTest(UUID id) {
    RuleSets.Tested tested = sets.newestTest(id);
    return ResponseEntity.ok(shown(tested.run(), tested.visits()));
  }

  @Override
  public ResponseEntity<RuleSet> publishRuleSet(UUID id, RuleSetPublishing wanted, String ifMatch) {
    return shown(
        HttpStatus.OK,
        sets.publish(
            id,
            ifMatch,
            wanted.getEffectiveFrom(),
            wanted.getNote(),
            Boolean.TRUE.equals(wanted.getOftenAccepted())));
  }

  private static ScrubRule.Wanted wanted(Rule rule) {
    new Faults()
        .unless(isWhole(rule.getPayers()), "#/payers", NO_GAPS)
        .unless(isWhole(rule.getPractices()), "#/practices", NO_GAPS)
        .raise();
    return new ScrubRule.Wanted(
        rule.getCode(),
        rule.getName(),
        rule.getSeverity() == null ? null : ScrubRule.Severity.valueOf(rule.getSeverity().name()),
        rule.getPayers(),
        rule.getPractices(),
        rule.getCondition(),
        rule.getMessage(),
        rule.getFix(),
        rule.getTarget() == null ? null : ScrubRule.Target.valueOf(rule.getTarget().name()));
  }

  private static boolean isWhole(List<?> values) {
    return values == null || values.stream().allMatch(Objects::nonNull);
  }

  private static ResponseEntity<RuleSet> shown(HttpStatus status, Detail detail) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(detail.head().version()))
        .body(
            new RuleSet(
                shown(detail.head()),
                detail.rules().stream()
                    .map(one -> new KeptRule(one.id(), shown(one.rule())))
                    .toList()));
  }

  @SuppressWarnings("unchecked")
  private static Rule shown(ScrubRule.Wanted rule) {
    return new Rule(
            rule.code(),
            rule.name(),
            ScrubSeverity.valueOf(rule.severity().name()),
            (Map<String, Object>) rule.condition(),
            rule.message(),
            rule.fix(),
            ScrubTarget.valueOf(rule.target().name()))
        .payers(rule.payers())
        .practices(rule.practices());
  }

  private static RuleSetHead shown(Head head) {
    return new RuleSetHead(
            head.id(),
            head.number(),
            RuleSetState.valueOf(head.state().name()),
            head.rules(),
            head.version())
        .effectiveFrom(head.effectiveFrom())
        .note(head.note())
        .publishedAt(head.publishedAt())
        .publishedBy(head.publishedBy());
  }

  private static RuleTest shown(TestRun run, Map<UUID, Visit> visits) {
    return new RuleTest(
            run.id(),
            RuleTest.StateEnum.valueOf(run.state().name()),
            run.setVersion(),
            run.encounters(),
            run.results().stream()
                .map(
                    one ->
                        new RuleTestResult(
                            one.code(),
                            ScrubSeverity.valueOf(one.severity().name()),
                            one.total(),
                            one.added(),
                            one.lost(),
                            shown(one.addedVisits(), visits),
                            shown(one.lostVisits(), visits)))
                .toList(),
            run.requestedAt())
        .finishedAt(run.finishedAt());
  }

  private static List<RuleTestVisit> shown(List<UUID> wanted, Map<UUID, Visit> visits) {
    return wanted.stream()
        .map(visits::get)
        .filter(Objects::nonNull)
        .map(one -> new RuleTestVisit(one.id(), one.day(), one.patientNumber()))
        .toList();
  }
}
