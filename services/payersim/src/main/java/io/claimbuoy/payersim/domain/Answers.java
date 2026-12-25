package io.claimbuoy.payersim.domain;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class Answers {

  private static final String VERSION = "005010X231A1";
  private static final DateTimeFormatter SHORT = format("uuMMdd*HHmm");
  private static final DateTimeFormatter LONG = format("uuuuMMdd*HHmm");

  private Answers() {}

  public static String envelopeRefused(SentEnvelope sent, int controlNumber, LocalDateTime now) {
    return interchange(
        sent.receiver(),
        sent.sender(),
        controlNumber,
        now,
        0,
        List.of("TA1*%09d*%s*%s*R*006".formatted(sent.controlNumber(), sent.date(), sent.time())));
  }

  public static String accepted(SentEnvelope sent, int controlNumber, LocalDateTime now) {
    List<String> segments = new ArrayList<>();
    segments.add(
        "GS*FA*%s*%s*%s*1*X*%s"
            .formatted(sent.receiver(), sent.sender(), LONG.format(now), VERSION));
    int number = 0;
    for (SentEnvelope.Group group : sent.groups()) {
      number++;
      List<String> answer = new ArrayList<>();
      answer.add("ST*999*%04d*%s".formatted(number, VERSION));
      answer.add("AK1*%s*%d*%s".formatted(group.type(), group.controlNumber(), versionOf(group)));
      for (SentEnvelope.Set set : group.sets()) {
        answer.add("AK2*%s*%s*%s".formatted(set.type(), set.controlNumber(), versionOf(group)));
        answer.add("IK5*A");
      }
      int sets = group.sets().size();
      answer.add("AK9*A*%d*%d*%d".formatted(sets, sets, sets));
      answer.add("SE*%d*%04d".formatted(answer.size() + 1, number));
      segments.addAll(answer);
    }
    segments.add("GE*%d*1".formatted(number));
    return interchange(sent.receiver(), sent.sender(), controlNumber, now, 1, segments);
  }

  private static String versionOf(SentEnvelope.Group group) {
    return group.type().equals("HP") ? "005010X221A1" : "005010X222A1";
  }

  private static String interchange(
      String from,
      String to,
      int controlNumber,
      LocalDateTime now,
      int groups,
      List<String> segments) {
    List<String> all = new ArrayList<>();
    all.add(
        "ISA*00*          *00*          *ZZ*%-15s*ZZ*%-15s*%s*^*00501*%09d*0*T*:"
            .formatted(from, to, SHORT.format(now), controlNumber));
    all.addAll(segments);
    all.add("IEA*%d*%09d".formatted(groups, controlNumber));
    return String.join("~\n", all) + "~\n";
  }

  private static DateTimeFormatter format(String pattern) {
    return DateTimeFormatter.ofPattern(pattern.replace("*", "'*'"), Locale.ROOT);
  }
}
