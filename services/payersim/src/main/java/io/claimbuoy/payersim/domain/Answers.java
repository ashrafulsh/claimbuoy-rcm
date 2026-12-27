package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class Answers {

  private static final String VERSION = "005010X231A1";
  private static final String FRONT_DOOR = "005010X214";
  private static final DateTimeFormatter DAY = format("uuuuMMdd");
  private static final DateTimeFormatter SHORT = format("uuMMdd*HHmm");
  private static final int NUMBER_FROM = 90;
  private static final int NUMBER_TO = 99;
  private static final Pattern TRAILER = Pattern.compile("(IEA\\*[0-9]+\\*)[0-9]{9}");
  static final DateTimeFormatter LONG = format("uuuuMMdd*HHmm");

  public record Checked(
      String pcn, String memberId, long chargeCents, String payerNumber, boolean isRefused) {

    @Override
    public String toString() {
      return "Checked[" + pcn + "]";
    }
  }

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

  public static String frontDoor(
      SentEnvelope sent, List<Checked> claims, int controlNumber, LocalDateTime now) {
    String day = DAY.format(now);
    long cents = claims.stream().mapToLong(Checked::chargeCents).sum();
    List<String> set = new ArrayList<>();
    set.add("ST*277*0001*" + FRONT_DOOR);
    set.add("BHT*0085*08*%09d*%s*TH".formatted(controlNumber, LONG.format(now)));
    set.add("HL*1**20*1");
    set.add("NM1*PR*2*DEMO PAYER*****PI*" + sent.receiver());
    set.add("TRN*1*%09d".formatted(controlNumber));
    set.add("HL*2*1*21*1");
    set.add("NM1*41*2*%1$s*****46*%1$s".formatted(sent.sender()));
    set.add("TRN*2*%09d".formatted(sent.controlNumber()));
    set.add("STC*ZZA1:ZZS02*%s*WQ*%s".formatted(day, dollars(cents)));
    set.add("HL*3*2*19*1");
    set.add("NM1*85*2*DEMO PRACTICE*****XX*9999999999");
    int level = 3;
    for (Checked claim : claims) {
      level++;
      set.add("HL*%d*3*PT".formatted(level));
      set.add("NM1*QC*1*DEMO PATIENT*****MI*" + claim.memberId());
      set.add("TRN*2*" + claim.pcn());
      set.add(
          (claim.isRefused() ? "STC*ZZA3:ZZS01:IL*%s*U*%s" : "STC*ZZA2:ZZS02*%s*WQ*%s")
              .formatted(day, dollars(claim.chargeCents())));
      if (!claim.isRefused()) {
        set.add("REF*1K*" + claim.payerNumber());
      }
    }
    set.add("SE*%d*0001".formatted(set.size() + 1));
    List<String> segments = new ArrayList<>();
    segments.add(
        "GS*HN*%s*%s*%s*1*X*%s"
            .formatted(sent.receiver(), sent.sender(), LONG.format(now), FRONT_DOOR));
    segments.addAll(set);
    segments.add("GE*1*1");
    return interchange(sent.receiver(), sent.sender(), controlNumber, now, 1, segments);
  }

  public static byte[] renumbered(byte[] file, int controlNumber) {
    String number = "%09d".formatted(controlNumber);
    String text = new String(file, US_ASCII);
    return (text.substring(0, NUMBER_FROM)
            + number
            + TRAILER.matcher(text.substring(NUMBER_TO)).replaceAll("$1" + number))
        .getBytes(US_ASCII);
  }

  static String dollars(long cents) {
    return BigDecimal.valueOf(cents, 2).toPlainString();
  }

  private static String versionOf(SentEnvelope.Group group) {
    return group.type().equals("HP") ? "005010X221A1" : "005010X222A1";
  }

  static String interchange(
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
