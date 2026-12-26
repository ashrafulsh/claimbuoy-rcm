package io.claimbuoy.billing.domain.scrub;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.Encounter.Fault;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class RuleSchemaTest {

  private static final JsonMapper JSON = JsonMapper.shared();

  @Test
  void refusesUnknownField() {
    Fault fault = faults("{'eq':['line.colour','red']}").getFirst();

    assertThat(fault.pointer()).isEqualTo("#/condition/eq/0");
    assertThat(fault.detail())
        .startsWith("Use one of these fields: ")
        .contains("payer.id", "claim.filingDaysLeft")
        .doesNotContain("line.code");
    assertThat(
            faults("{'forAny':'lines','where':{'eq':['line.colour','red']}}").getFirst().detail())
        .contains("line.code")
        .doesNotContain("diagnosis.code");
  }

  @Test
  void refusesDepthNine() {
    assertThat(faults(nested(8))).isEmpty();
    assertThat(faults(nested(9)))
        .singleElement()
        .satisfies(
            fault -> {
              assertThat(fault.pointer()).isEqualTo("#/condition" + "/not".repeat(8));
              assertThat(fault.detail()).isEqualTo("A condition is at most 8 levels deep.");
            });
    assertThat(faults(nested(400))).hasSize(1);
    String leaf = "{'exists':'payer.id'}";
    assertThat(faults("{'all':[".repeat(7) + leaf + "]}".repeat(7))).isEmpty();
    assertThat(faults("{'any':[".repeat(8) + leaf + "]}".repeat(8))).hasSize(1);
    String loop = "{'forAny':'lines','where':";
    assertThat(faults(loop + "{'not':".repeat(6) + leaf + "}".repeat(7))).isEmpty();
    assertThat(faults(loop + "{'not':".repeat(7) + leaf + "}".repeat(8))).hasSize(1);
  }

  @Test
  void refusesMoreThanAHundredNodes() {
    assertThat(faults(wide(99))).isEmpty();
    assertThat(faults(wide(100)))
        .containsExactly(new Fault("#/condition", "A condition has at most 100 parts."));
  }

  @ParameterizedTest(name = "{0} is wrong at {1}")
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        "[] | #/condition",
        "null | #/condition",
        "'text' | #/condition",
        "{} | #/condition",
        "{'eval':'1'} | #/condition",
        "{'all':[]} | #/condition/all",
        "{'any':{}} | #/condition/any",
        "{'not':[]} | #/condition/not",
        "{'eq':['payer.id','A'],'ne':['payer.id','B']} | #/condition",
        "{'eq':['payer.id']} | #/condition/eq",
        "{'eq':['payer.id',5]} | #/condition/eq/1",
        "{'eq':['payer.id','']} | #/condition/eq/1",
        "{'eq':['payer.id',null]} | #/condition/eq/1",
        "{'eq':['patient.age','5']} | #/condition/eq/1",
        "{'eq':['patient.age',5.5]} | #/condition/eq/1",
        "{'eq':['patient.age',99999999999999999999]} | #/condition/eq/1",
        "{'eq':['patient.hasAddress','yes']} | #/condition/eq/1",
        "{'gt':['patient.hasAddress',true]} | #/condition/gt",
        "{'gt':['payer.id','A']} | #/condition/gt",
        "{'gt':['encounter.date','4 January']} | #/condition/gt/1",
        "{'eq':['payer.kind','GOVERMENT']} | #/condition/eq/1",
        "{'in':['payer.id','A']} | #/condition/in/1",
        "{'in':['payer.id',[]]} | #/condition/in/1",
        "{'in':['payer.id',['A',5]]} | #/condition/in/1",
        "{'matches':['patient.age','4*']} | #/condition/matches",
        "{'matches':['payer.id','']} | #/condition/matches/1",
        "{'exists':'nothing'} | #/condition/exists",
        "{'eq':['line.code','A']} | #/condition/eq/0",
        "{'missing':'diagnosis.code'} | #/condition/missing",
        "{'forAny':'lines','where':{'eq':['diagnosis.code','A']}} | #/condition/where/eq/0",
        "{'where':{'exists':'payer.id'},'any':[]} | #/condition",
        "{'count':['payer.id','eq',1]} | #/condition/count/0",
        "{'count':['lines','in',1]} | #/condition/count/1",
        "{'count':['lines','eq','1']} | #/condition/count/2",
        "{'forAny':'patients','where':{'exists':'payer.id'}} | #/condition/forAny",
        "{'forAny':'lines'} | #/condition",
        "{'not':{'forEach':'lines','where':{'exists':'line.auth'}}} | #/condition/not/forEach",
        "{'forAny':'lines','where':{'forAny':'lines','where':{'exists':'line.auth'}}} | #/condition/where/forAny",
        "{'pairConflict':'line'} | #/condition/pairConflict",
        "{'forAny':'lines','where':{'unitsOver':'visit'}} | #/condition/where/unitsOver"
      })
  void refusesWhatIsNotInTheLanguage(String condition, String pointer) {
    assertThat(faults(condition)).extracting(Fault::pointer).containsExactly(pointer);
  }

  @Test
  void aListOfValuesHasAnEnd() {
    String most = "'A'" + ",'A'".repeat(99);

    assertThat(faults("{'in':['payer.id',[" + most + "]]}")).isEmpty();
    assertThat(faults("{'in':['payer.id',[" + most + ",'A']]}")).hasSize(1);
    assertThat(faults("{'eq':['payer.id','" + "A".repeat(61) + "']}")).hasSize(1);
  }

  @Test
  void aRuleNamesWhatIsWrongInItsOtherParts() {
    Object condition = tree("{'forAny':'lines','where':{'exists':'line.auth'}}");
    ScrubRule.Wanted right = wanted("AUTH-001", "Line {line.no} of {payer.id}", condition);

    assertThat(right.read().faults()).isEmpty();
    assertThat(right.read().rule().code()).isEqualTo("AUTH-001");
    assertThat(pointers(wanted("auth 1", "Seen", condition))).containsExactly("#/code");
    assertThat(pointers(wanted("AUTH-001", " ", condition))).containsExactly("#/message");
    assertThat(pointers(wanted("AUTH-001", "Seen {line.colour}", condition)))
        .containsExactly("#/message");
    assertThat(pointers(wanted("AUTH-001", "Seen {diagnosis.no}", condition)))
        .containsExactly("#/message");
    assertThat(pointers(wanted("AUTH-001", "Seen {line.no", condition)))
        .containsExactly("#/message");
    assertThat(pointers(wanted("AUTH-001", "Line {line.no}", tree("{'exists':'payer.id'}"))))
        .containsExactly("#/message");
    assertThat(
            pointers(
                new ScrubRule.Wanted(null, null, null, null, null, condition, null, null, null)))
        .containsExactlyInAnyOrder(
            "#/code", "#/name", "#/severity", "#/message", "#/fix", "#/target");
    assertThat(
            pointers(
                new ScrubRule.Wanted(
                    "AUTH-001",
                    "n",
                    ScrubRule.Severity.ERROR,
                    List.of("ZZPAY01", "ZZPAY01"),
                    List.of("no practice"),
                    condition,
                    "m",
                    "f",
                    ScrubRule.Target.LINE)))
        .containsExactlyInAnyOrder("#/payers", "#/practices");
  }

  @Test
  void whatIsReadIsWrittenTheSame() {
    Object tree =
        tree(
            "{'all':[{'not':{'in':['payer.id',['A','B']]}},{'forAny':'lines','where':"
                + "{'any':[{'count':['line.modifiers','gte',2]},{'missing':'line.pointers'},"
                + "{'gt':['line.charge',100]},{'authNeeded':'line'}]}}]}");

    ConditionReader.Read read = ConditionReader.read(tree, "#");

    assertThat(read.faults()).isEmpty();
    assertThat(JSON.writeValueAsString(read.condition().tree()))
        .isEqualTo(JSON.writeValueAsString(tree));
    assertThat(read.condition().fields())
        .isEqualTo(
            Set.of(
                Field.PAYER_ID,
                Field.LINE_MODIFIERS,
                Field.LINE_POINTERS,
                Field.LINE_CHARGE,
                Field.LINE_AUTH));
  }

  private static ScrubRule.Wanted wanted(String code, String message, Object condition) {
    return new ScrubRule.Wanted(
        code,
        "Name",
        ScrubRule.Severity.ERROR,
        List.of(),
        List.of(),
        condition,
        message,
        "Fix",
        ScrubRule.Target.LINE);
  }

  private static List<String> pointers(ScrubRule.Wanted wanted) {
    return wanted.read().faults().stream().map(Fault::pointer).toList();
  }

  private static String nested(int depth) {
    return "{'not':".repeat(depth - 1) + "{'exists':'payer.id'}" + "}".repeat(depth - 1);
  }

  private static String wide(int parts) {
    return "{'all':[{'exists':'payer.id'}" + ",{'exists':'payer.id'}".repeat(parts - 1) + "]}";
  }

  private static List<Fault> faults(String condition) {
    return ConditionReader.read(tree(condition), "#/condition").faults();
  }

  private static Object tree(String text) {
    return JSON.readValue(text.replace('\'', '"'), Object.class);
  }
}
