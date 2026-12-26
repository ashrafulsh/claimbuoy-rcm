package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public record StatusQuestion(
    SentEnvelope envelope,
    List<String> levels,
    String number,
    String memberId,
    String pcn,
    String day) {

  private static final String GROUP = "HR";

  public StatusQuestion {
    levels = List.copyOf(levels);
  }

  public static Optional<StatusQuestion> read(byte[] body) {
    return SentEnvelope.read(body)
        .filter(sent -> sent.groups().size() == 1)
        .filter(sent -> sent.groups().getFirst().type().equals(GROUP))
        .filter(sent -> sent.groups().getFirst().sets().size() == 1)
        .flatMap(sent -> read(sent, new String(body, ISO_8859_1)));
  }

  private static Optional<StatusQuestion> read(SentEnvelope sent, String text) {
    List<String> levels = new ArrayList<>();
    String number = "";
    String member = "";
    String pcn = "";
    String day = "";
    for (String line : text.split("~")) {
      String segment = line.strip();
      String[] parts = segment.split("\\*", -1);
      switch (parts[0]) {
        case "HL", "NM1", "TRN" -> levels.add(segment);
        case "BHT" -> number = parts[3];
        case "DTP" -> day = segment;
        default -> {}
      }
      if (segment.startsWith("NM1*IL*") && parts.length > 9) {
        member = parts[9];
      } else if (segment.startsWith("REF*EJ*")) {
        pcn = parts[2];
      }
    }
    return number.isEmpty() || member.isEmpty() || pcn.isEmpty() || day.isEmpty()
        ? Optional.empty()
        : Optional.of(new StatusQuestion(sent, levels, number, member, pcn, day));
  }

  @Override
  public String toString() {
    return "StatusQuestion[" + number + "]";
  }
}
