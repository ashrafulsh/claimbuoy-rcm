package io.claimbuoy.payersim.domain;

import io.claimbuoy.payersim.domain.Answers.Checked;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class StatusReply {

  private static final String VERSION = "005010X212";

  private StatusReply() {}

  public static String to(
      StatusQuestion question, Optional<Checked> claim, int controlNumber, LocalDateTime now) {
    List<String> set = new ArrayList<>();
    set.add("ST*277*0001*" + VERSION);
    set.add("BHT*0010*08*%09d*%s*DG".formatted(controlNumber, Answers.LONG.format(now)));
    question.levels().forEach(line -> set.add(line.replaceFirst("^TRN\\*1", "TRN*2")));
    String day = DateTimeFormatter.BASIC_ISO_DATE.format(now);
    Optional<Checked> known = claim.filter(one -> !one.isRefused());
    set.add(
        known
            .map(one -> "STC*ZZP1:ZZS02*%s**%s".formatted(day, Answers.dollars(one.chargeCents())))
            .orElseGet(() -> "STC*ZZA3:ZZS01:IL*" + day));
    known.ifPresent(one -> set.add("REF*1K*" + one.payerNumber()));
    set.add("REF*EJ*" + question.pcn());
    set.add(question.day());
    set.add("SE*%d*0001".formatted(set.size() + 1));
    SentEnvelope sent = question.envelope();
    List<String> group = new ArrayList<>();
    group.add(
        "GS*HN*%s*%s*%s*1*X*%s"
            .formatted(sent.receiver(), sent.sender(), Answers.LONG.format(now), VERSION));
    group.addAll(set);
    group.add("GE*1*1");
    return Answers.interchange(sent.receiver(), sent.sender(), controlNumber, now, 1, group);
  }
}
