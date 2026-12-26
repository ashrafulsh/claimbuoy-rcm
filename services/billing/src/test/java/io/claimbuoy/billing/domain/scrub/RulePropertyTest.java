package io.claimbuoy.billing.domain.scrub;

import static io.claimbuoy.billing.domain.scrub.Subjects.covered;
import static io.claimbuoy.billing.domain.scrub.Subjects.line;
import static io.claimbuoy.billing.domain.scrub.Subjects.subject;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.Encounter.State;
import io.claimbuoy.billing.domain.scrub.Condition.Operator;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Times;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RulePropertyTest {

  private static final List<ScrubSubject> SUBJECTS =
      List.of(
          subject(line(1, "ZZ101"), line(2, "ZZ201", List.of("Z1"), 3)),
          subject(covered("ZZPAY02"), new Times(400, null, null), line(1, "ZZ201")),
          subject(null, new Times(1, null, null), line(1, "ZZ301", List.of(), 9)));

  @Test
  void theOrderOfThePartsAndASecondLookChangeNothing() {
    Random chance = new Random(20261226);
    int fired = 0;
    for (int run = 0; run < 2_000; run++) {
      Condition where = random(chance, 4);
      Condition turned = shuffled(where, chance);
      for (ScrubSubject subject : SUBJECTS) {
        List<ScrubFinding> found = findings(where, subject);
        assertThat(findings(where, subject)).isEqualTo(found);
        assertThat(findings(turned, subject)).isEqualTo(found);
        fired += found.size();
      }
    }
    assertThat(fired).isBetween(1_000, 11_000);
  }

  @Test
  void theContentOfAClaimDoesNotAgeButItsHashOfTheDayDoes() {
    ScrubSubject today = subject(covered("ZZPAY01"), new Times(5, null, 9), line(1, "ZZ101"));
    ScrubSubject later = subject(covered("ZZPAY01"), new Times(6, null, 8), line(1, "ZZ101"));
    ScrubSubject other = subject(covered("ZZPAY01"), new Times(5, null, 9), line(1, "ZZ102"));

    assertThat(later.contentHash()).isEqualTo(today.contentHash());
    assertThat(later.hash(State.OPEN)).isNotEqualTo(today.hash(State.OPEN));
    assertThat(other.contentHash()).isNotEqualTo(today.contentHash());
    assertThat(today.hash(State.FINALIZED)).hasSize(64).isNotEqualTo(today.hash(State.OPEN));
  }

  private static List<ScrubFinding> findings(Condition where, ScrubSubject subject) {
    return new ScrubRule(
            "TRY-001",
            "Try",
            ScrubRule.Severity.ERROR,
            new ScrubRule.Scope(Set.of(), Set.of()),
            new Condition.Loop(true, Field.In.LINES, where),
            "Line {line.no}",
            "Do it",
            ScrubRule.Target.LINE)
        .findings(subject);
  }

  private static Condition random(Random chance, int depth) {
    return switch (chance.nextInt(depth > 0 ? 7 : 4)) {
      case 0 -> new Condition.Compare(Operator.EQ, Field.PAYER_ID, List.of("ZZPAY02"));
      case 1 ->
          new Condition.Compare(Operator.GT, Field.LINE_UNITS, List.of((long) chance.nextInt(5)));
      case 2 -> new Condition.Compare(Operator.NE, Field.LINE_MODIFIERS, List.of("Z1"));
      case 3 -> new Condition.Present(chance.nextBoolean(), Field.LINE_MODIFIERS);
      case 4 -> new Condition.All(parts(chance, depth));
      case 5 -> new Condition.AnyOf(parts(chance, depth));
      default -> new Condition.Not(random(chance, depth - 1));
    };
  }

  private static List<Condition> parts(Random chance, int depth) {
    List<Condition> parts = new ArrayList<>();
    for (int at = 0; at <= chance.nextInt(3); at++) {
      parts.add(random(chance, depth - 1));
    }
    return parts;
  }

  private static Condition shuffled(Condition one, Random chance) {
    return switch (one) {
      case Condition.All(List<Condition> parts) -> new Condition.All(shuffled(parts, chance));
      case Condition.AnyOf(List<Condition> parts) -> new Condition.AnyOf(shuffled(parts, chance));
      case Condition.Not(Condition part) -> new Condition.Not(shuffled(part, chance));
      default -> one;
    };
  }

  private static List<Condition> shuffled(List<Condition> parts, Random chance) {
    List<Condition> turned =
        new ArrayList<>(parts.stream().map(one -> shuffled(one, chance)).toList());
    Collections.shuffle(turned, chance);
    return turned;
  }
}
