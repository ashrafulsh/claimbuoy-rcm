package io.claimbuoy.billing.domain.scrub;

import static io.claimbuoy.billing.domain.scrub.Subjects.DAY;
import static io.claimbuoy.billing.domain.scrub.Subjects.authorized;
import static io.claimbuoy.billing.domain.scrub.Subjects.line;
import static io.claimbuoy.billing.domain.scrub.Subjects.subject;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;

import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Line;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Person;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Times;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class RuleEvaluatorTest {

  private static final JsonMapper JSON = JsonMapper.shared();

  private static final ScrubSubject VISIT =
      subject(
          line(1, "ZZ101"),
          line(2, "ZZ201", List.of("Z1", "59"), 3),
          new Line(
              3,
              "ZZ301",
              true,
              List.of(),
              2,
              90_000,
              List.of(),
              AuthNeed.Result.MISSING,
              null,
              1,
              true,
              "ZZ101",
              true,
              true));

  private static final ScrubSubject SELF_PAY =
      new ScrubSubject(
          null,
          "QFP",
          "1999999984",
          "207Q00000X",
          new Person(null, true, false),
          DAY,
          "11",
          List.of(),
          List.of(line(1, "ZZ101")),
          new Times(10, null, null),
          "1");

  @ParameterizedTest(name = "{0} is {1}")
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        "{'eq':['payer.id','ZZPAY01']} | true",
        "{'eq':['payer.id','ZZPAY02']} | false",
        "{'eq':['patient.hasAddress',true]} | true",
        "{'eq':['patient.hasAddress',false]} | false",
        "{'ne':['payer.kind','GOVERNMENT']} | true",
        "{'ne':['payer.kind','COMMERCIAL']} | false",
        "{'in':['payer.id',['ZZPAY02','ZZPAY01']]} | true",
        "{'in':['payer.id',['ZZPAY02','ZZPAY03']]} | false",
        "{'notIn':['encounter.place',['21','22']]} | true",
        "{'notIn':['encounter.place',['11','22']]} | false",
        "{'gt':['patient.age',45]} | true",
        "{'gt':['patient.age',46]} | false",
        "{'gte':['patient.age',46]} | true",
        "{'gte':['patient.age',47]} | false",
        "{'lt':['claim.filingDaysLeft',81]} | true",
        "{'lt':['claim.filingDaysLeft',80]} | false",
        "{'lte':['claim.filingDaysLeft',80]} | true",
        "{'lte':['claim.filingDaysLeft',79]} | false",
        "{'gte':['encounter.date','2027-01-04']} | true",
        "{'gt':['encounter.date','2027-01-04']} | false",
        "{'exists':'coverage.eligibilityDays'} | true",
        "{'missing':'coverage.eligibilityDays'} | false",
        "{'count':['lines','gte',3]} | true",
        "{'count':['lines','gt',3]} | false",
        "{'matches':['provider.taxonomy','207*']} | true",
        "{'matches':['provider.taxonomy','208*']} | false",
        "{'all':[{'eq':['payer.id','ZZPAY01']},{'gt':['patient.age',45]}]} | true",
        "{'all':[{'eq':['payer.id','ZZPAY01']},{'gt':['patient.age',46]}]} | false",
        "{'any':[{'eq':['payer.id','ZZPAY02']},{'gt':['patient.age',45]}]} | true",
        "{'any':[{'eq':['payer.id','ZZPAY02']},{'gt':['patient.age',46]}]} | false",
        "{'not':{'eq':['payer.id','ZZPAY02']}} | true",
        "{'not':{'eq':['payer.id','ZZPAY01']}} | false",
        "{'forAny':'lines','where':{'eq':['line.code','ZZ201']}} | true",
        "{'forAny':'lines','where':{'eq':['line.code','ZZ999']}} | false",
        "{'forEach':'diagnoses','where':{'eq':['diagnosis.code','ZZD01']}} | true",
        "{'forEach':'diagnoses','where':{'eq':['diagnosis.valid',false]}} | false",
        "{'forAny':'lines','where':{'eq':['line.modifiers','59']}} | true",
        "{'forAny':'lines','where':{'eq':['line.modifiers','Z9']}} | false",
        "{'forAny':'lines','where':{'all':[{'eq':['line.no',2]},{'ne':['line.modifiers','Z1']}]}} | false",
        "{'forAny':'lines','where':{'count':['line.modifiers','eq',2]}} | true",
        "{'forAny':'lines','where':{'notIn':['line.modifiers',['Z8','Z9']]}} | true",
        "{'forAny':'lines','where':{'notIn':['line.modifiers',['59','Z9']]}} | false",
        "{'forAny':'lines','where':{'in':['line.modifiers',['59','Z9']]}} | true",
        "{'forAny':'lines','where':{'forAny':'diagnoses','where':{'eq':['diagnosis.no',2]}}} | false",
        "{'count':['diagnoses','ne',1]} | false",
        "{'forAny':'lines','where':{'missing':'line.pointers'}} | true",
        "{'forAny':'lines','where':{'pairConflict':'line'}} | true",
        "{'forAny':'lines','where':{'all':[{'eq':['line.no',1]},{'pairConflict':'line'}]}} | false",
        "{'forAny':'lines','where':{'unitsOver':'line'}} | true",
        "{'forAny':'lines','where':{'all':[{'eq':['line.no',1]},{'unitsOver':'line'}]}} | false",
        "{'forAny':'lines','where':{'authNeeded':'line'}} | true",
        "{'forAny':'lines','where':{'all':[{'eq':['line.no',1]},{'authNeeded':'line'}]}} | false",
        "{'forAny':'lines','where':{'duplicateOfEncounter':'line'}} | true",
        "{'forAny':'lines','where':{'all':[{'eq':['line.no',1]},{'duplicateOfEncounter':'line'}]}} | false",
        "{'forAny':'lines','where':{'forAny':'diagnoses','where':{'all':[{'eq':['line.no',3]},{'eq':['diagnosis.no',1]}]}}} | true"
      })
  void everyOperatorIsTrueAndFalse(String condition, boolean wanted) {
    assertThat(holds(condition, VISIT)).isEqualTo(wanted);
  }

  @ParameterizedTest(name = "{0} is {1} without a value")
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        "{'eq':['payer.id','ZZPAY01']} | false",
        "{'ne':['payer.id','ZZPAY01']} | false",
        "{'in':['payer.id',['ZZPAY01']]} | false",
        "{'notIn':['payer.id',['ZZPAY01']]} | false",
        "{'gt':['patient.age',1]} | false",
        "{'gte':['patient.age',1]} | false",
        "{'lt':['patient.age',1]} | false",
        "{'lte':['patient.age',1]} | false",
        "{'matches':['payer.id','*']} | false",
        "{'exists':'payer.id'} | false",
        "{'missing':'payer.id'} | true",
        "{'forAny':'lines','where':{'ne':['line.modifiers','Z1']}} | false",
        "{'forAny':'lines','where':{'missing':'line.modifiers'}} | true",
        "{'count':['diagnoses','eq',0]} | true"
      })
  void aComparisonWithAMissingValueIsFalse(String condition, boolean wanted) {
    assertThat(holds(condition, SELF_PAY)).isEqualTo(wanted);
  }

  @Test
  void forEachNamesEveryLineAndForAnyTheFirst() {
    String where = "'lines','where':{'gte':['line.units',2]}}";
    String text = "Line {line.no} has {line.units} units of {line.code} for {line.charge}.";

    assertThat(rule("{'forEach':" + where, text).findings(VISIT))
        .extracting(ScrubFinding::lineNo, ScrubFinding::message)
        .containsExactly(
            tuple(2, "Line 2 has 3 units of ZZ201 for $135.00."),
            tuple(3, "Line 3 has 2 units of ZZ301 for $900.00."));
    assertThat(rule("{'forAny':" + where, text).findings(VISIT))
        .extracting(ScrubFinding::lineNo)
        .containsExactly(2);
  }

  @Test
  void aFindingKeepsTheValuesThatWereRead() {
    ScrubRule rule =
        rule(
            "{'forEach':'lines','where':{'in':['line.auth',['MISSING','EXPIRED']]}}",
            "Line {line.no}: {line.code} needs an authorization.");

    ScrubFinding found =
        rule.findings(subject(authorized(1, "ZZ301", AuthNeed.Result.MISSING, null))).getFirst();

    assertThat(found.inputs())
        .containsExactly(
            entry("line.no", 1L), entry("line.code", "ZZ301"), entry("line.auth", "MISSING"));
    assertThat(found.message()).isEqualTo("Line 1: ZZ301 needs an authorization.");
    assertThat(found.severity()).isEqualTo(ScrubRule.Severity.WARNING);
  }

  @Test
  void aValueThatIsNotThereIsSaidSo() {
    assertThat(
            rule("{'missing':'claim.filingEnds'}", "Send by {claim.filingEnds}.")
                .findings(SELF_PAY)
                .getFirst())
        .satisfies(
            found -> {
              assertThat(found.message()).isEqualTo("Send by (nothing).");
              assertThat(found.inputs()).isEmpty();
              assertThat(found.lineNo()).isNull();
            });
  }

  @Test
  void theScopeLimitsARuleToPayersAndPractices() {
    assertThat(scoped(Set.of("ZZPAY01"), Set.of()).findings(VISIT)).hasSize(1);
    assertThat(scoped(Set.of("ZZPAY02"), Set.of()).findings(VISIT)).isEmpty();
    assertThat(scoped(Set.of("ZZPAY02"), Set.of()).findings(SELF_PAY)).isEmpty();
    assertThat(scoped(Set.of(), Set.of("QFP", "MGO")).findings(VISIT)).hasSize(1);
    assertThat(scoped(Set.of(), Set.of("MGO")).findings(VISIT)).isEmpty();
  }

  @Test
  void aRuleThatFailsIsAnErrorAndNeverSilent() {
    ScrubRule broken =
        new ScrubRule(
            "BAD-001",
            "Broken",
            ScrubRule.Severity.WARNING,
            new ScrubRule.Scope(Set.of(), Set.of()),
            new Condition.Compare(Condition.Operator.GT, Field.PAYER_ID, List.of(1L)),
            "Never seen",
            "Never seen",
            ScrubRule.Target.LINE);

    assertThat(broken.findings(VISIT))
        .singleElement()
        .satisfies(
            found -> {
              assertThat(found.severity()).isEqualTo(ScrubRule.Severity.ERROR);
              assertThat(found.message()).isEqualTo("Rule BAD-001 could not be evaluated.");
            });
  }

  private static ScrubRule scoped(Set<String> payers, Set<String> practices) {
    return new ScrubRule(
        "TRY-001",
        "Try",
        ScrubRule.Severity.WARNING,
        new ScrubRule.Scope(payers, practices),
        condition("{'exists':'encounter.date'}"),
        "Seen",
        "Do it",
        ScrubRule.Target.VISIT);
  }

  static ScrubRule rule(String condition, String message) {
    return new ScrubRule(
        "TRY-001",
        "Try",
        ScrubRule.Severity.WARNING,
        new ScrubRule.Scope(Set.of(), Set.of()),
        condition(condition),
        message,
        "Do it",
        ScrubRule.Target.LINE);
  }

  static Condition condition(String text) {
    ConditionReader.Read read =
        ConditionReader.read(JSON.readValue(text.replace('\'', '"'), Object.class), "#/condition");
    assertThat(read.faults()).isEmpty();
    return read.condition();
  }

  private static boolean holds(String condition, ScrubSubject subject) {
    return !rule(condition, "Seen").findings(subject).isEmpty();
  }
}
