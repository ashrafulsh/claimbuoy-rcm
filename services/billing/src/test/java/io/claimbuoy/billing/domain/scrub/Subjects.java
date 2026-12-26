package io.claimbuoy.billing.domain.scrub;

import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.CoveredBy;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Diagnosis;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Line;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Person;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Times;
import java.time.LocalDate;
import java.util.List;

final class Subjects {

  static final LocalDate DAY = LocalDate.of(2027, 1, 4);

  private Subjects() {}

  static CoveredBy covered(String payer) {
    return new CoveredBy(payer, Payer.Kind.COMMERCIAL, 1, Coverage.Relationship.SELF, 3);
  }

  static Line line(int no, String code) {
    return new Line(
        no,
        code,
        true,
        List.of(),
        1,
        13_500,
        List.of(1),
        AuthNeed.Result.NOT_NEEDED,
        null,
        null,
        false,
        null,
        false,
        false);
  }

  static Line line(int no, String code, List<String> modifiers, int units) {
    return new Line(
        no,
        code,
        true,
        modifiers,
        units,
        13_500,
        List.of(1),
        AuthNeed.Result.NOT_NEEDED,
        null,
        null,
        false,
        null,
        false,
        false);
  }

  static Line authorized(int no, String code, AuthNeed.Result result, Integer left) {
    return new Line(
        no,
        code,
        true,
        List.of(),
        1,
        13_500,
        List.of(1),
        result,
        left,
        null,
        false,
        null,
        false,
        false);
  }

  static ScrubSubject subject(CoveredBy payer, Times times, Line... lines) {
    return new ScrubSubject(
        payer,
        "QFP",
        "1999999984",
        "207Q00000X",
        new Person(46, true, true),
        DAY,
        "11",
        List.of(new Diagnosis(1, "ZZD01", true)),
        List.of(lines),
        times,
        "1");
  }

  static ScrubSubject subject(Line... lines) {
    return subject(covered("ZZPAY01"), new Times(10, DAY.plusDays(90), 80), lines);
  }
}
