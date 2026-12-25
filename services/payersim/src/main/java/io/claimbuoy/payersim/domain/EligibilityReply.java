package io.claimbuoy.payersim.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public final class EligibilityReply {

  private static final String VERSION = "005010X279A1";
  private static final int NOT_COVERED = 19;

  private EligibilityReply() {}

  public static String to(
      EligibilityQuestion question, int controlNumber, LocalDateTime now, LocalDate today) {
    List<String> set = new ArrayList<>();
    set.add("ST*271*0001*" + VERSION);
    set.add("BHT*0022*11*%s*%s".formatted(question.number(), Answers.LONG.format(now)));
    question.levels().forEach(line -> set.add(line.replaceFirst("^TRN\\*1", "TRN*2")));
    set.addAll(benefits(question, today));
    set.add("SE*%d*0001".formatted(set.size() + 1));
    SentEnvelope sent = question.envelope();
    List<String> group = new ArrayList<>();
    group.add(
        "GS*HB*%s*%s*%s*1*X*%s"
            .formatted(sent.receiver(), sent.sender(), Answers.LONG.format(now), VERSION));
    group.addAll(set);
    group.add("GE*1*1");
    return Answers.interchange(sent.receiver(), sent.sender(), controlNumber, now, 1, group);
  }

  private static List<String> benefits(EligibilityQuestion question, LocalDate today) {
    String type = question.serviceType();
    DateTimeFormatter day = DateTimeFormatter.BASIC_ISO_DATE;
    if (question.scenario() == NOT_COVERED) {
      LocalDate last = today.withDayOfMonth(1).minusDays(1);
      return List.of(
          "DTP*307*RD8*%s-%s".formatted(day.format(last.withDayOfYear(1)), day.format(last)),
          "EB*6**" + type);
    }
    return List.of(
        "DTP*307*D8*" + day.format(today.withDayOfYear(1)),
        "EB*1**" + type,
        "EB*B*IND*" + type + "****20",
        "EB*A*IND*" + type + "*****.2",
        "EB*C*IND*" + type + "***23*500",
        "EB*C*IND*" + type + "***29*100");
  }
}
