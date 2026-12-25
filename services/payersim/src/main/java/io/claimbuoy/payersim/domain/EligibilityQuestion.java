package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record EligibilityQuestion(
    SentEnvelope envelope,
    String setControl,
    String number,
    List<String> levels,
    String serviceType,
    String memberId) {

  private static final String GROUP = "HS";
  private static final Pattern SCENARIO = Pattern.compile("(0[1-9]|1[0-9]|20)$");

  public EligibilityQuestion {
    levels = List.copyOf(levels);
  }

  public static Optional<EligibilityQuestion> read(byte[] body) {
    return SentEnvelope.read(body)
        .filter(sent -> sent.groups().size() == 1)
        .filter(sent -> sent.groups().getFirst().type().equals(GROUP))
        .filter(sent -> sent.groups().getFirst().sets().size() == 1)
        .flatMap(sent -> read(sent, new String(body, ISO_8859_1)));
  }

  private static Optional<EligibilityQuestion> read(SentEnvelope sent, String text) {
    List<String> levels = new ArrayList<>();
    String number = "";
    String member = "";
    String type = "";
    for (String line : text.split("~")) {
      String segment = line.strip();
      String[] parts = segment.split("\\*", -1);
      switch (parts[0]) {
        case "HL", "NM1", "TRN" -> levels.add(segment);
        case "BHT" -> number = parts[3];
        case "EQ" -> type = parts[1];
        default -> {}
      }
      if (segment.startsWith("NM1*IL*") && parts.length > 9) {
        member = parts[9];
      }
    }
    return number.isEmpty() || member.isEmpty() || type.isEmpty()
        ? Optional.empty()
        : Optional.of(
            new EligibilityQuestion(
                sent,
                sent.groups().getFirst().sets().getFirst().controlNumber(),
                number,
                levels,
                type,
                member));
  }

  public int scenario() {
    Matcher end = SCENARIO.matcher(memberId);
    return end.find() ? Integer.parseInt(end.group()) : 1;
  }

  @Override
  public String toString() {
    return "EligibilityQuestion[" + number + "]";
  }
}
