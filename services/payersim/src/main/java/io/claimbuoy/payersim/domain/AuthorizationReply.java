package io.claimbuoy.payersim.domain;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public final class AuthorizationReply {

  private static final String VERSION = "005010X217";
  private static final String REFUSED = "HCR*A3**0F";

  private AuthorizationReply() {}

  public static String to(
      AuthorizationQuestion question, Ruling ruling, int controlNumber, LocalDateTime now) {
    Asked asked = question.asked();
    List<String> set = new ArrayList<>();
    set.add("ST*278*0001*" + VERSION);
    set.add("BHT*0007*11*%s*%s*18".formatted(asked.trace(), Answers.LONG.format(now)));
    question.levels().forEach(line -> set.add(line.replaceFirst("^TRN\\*1", "TRN*2")));
    set.add(
        switch (ruling.state()) {
          case APPROVED -> "HCR*A1*" + ruling.number();
          case PARTIAL -> "HCR*A2*" + ruling.number();
          case DENIED -> REFUSED;
          case PENDED -> "HCR*A4";
        });
    if (ruling.state() == Ruling.State.APPROVED || ruling.state() == Ruling.State.PARTIAL) {
      set.addAll(services(question, ruling));
    }
    set.add("SE*%d*0001".formatted(set.size() + 1));
    SentEnvelope sent = question.envelope();
    List<String> group = new ArrayList<>();
    group.add(
        "GS*HI*%s*%s*%s*1*X*%s"
            .formatted(sent.receiver(), sent.sender(), Answers.LONG.format(now), VERSION));
    group.addAll(set);
    group.add("GE*1*1");
    return Answers.interchange(sent.receiver(), sent.sender(), controlNumber, now, 1, group);
  }

  private static List<String> services(AuthorizationQuestion question, Ruling ruling) {
    List<String> levels =
        question.levels().stream().filter(line -> line.startsWith("HL*")).toList();
    int event = Integer.parseInt(levels.getLast().split("\\*")[1]);
    List<String> all = new ArrayList<>();
    int place = 0;
    for (Asked.Service service : question.asked().services()) {
      int given = ruling.units().get(place);
      place++;
      all.add("HL*%d*%d*SS*0".formatted(event + place, event));
      all.add(
          given == 0
              ? REFUSED
              : "HCR*%s*%s".formatted(given < service.units() ? "A6" : "A1", ruling.number()));
      all.add("DTP*472*" + days(service));
      all.add("SV1*HC:%s**UN*%d".formatted(service.code(), given == 0 ? service.units() : given));
    }
    return all;
  }

  private static String days(Asked.Service service) {
    DateTimeFormatter day = DateTimeFormatter.BASIC_ISO_DATE;
    return service.first().equals(service.last())
        ? "D8*" + day.format(service.first())
        : "RD8*%s-%s".formatted(day.format(service.first()), day.format(service.last()));
  }
}
