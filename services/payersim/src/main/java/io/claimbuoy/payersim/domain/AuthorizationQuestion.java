package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public record AuthorizationQuestion(SentEnvelope envelope, List<String> levels, Asked asked) {

  private static final String GROUP = "HI";
  private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

  public AuthorizationQuestion {
    levels = List.copyOf(levels);
  }

  public static Optional<AuthorizationQuestion> read(byte[] body) {
    return SentEnvelope.read(body)
        .filter(sent -> sent.groups().size() == 1)
        .filter(sent -> sent.groups().getFirst().type().equals(GROUP))
        .filter(sent -> sent.groups().getFirst().sets().size() == 1)
        .flatMap(sent -> read(sent, new String(body, ISO_8859_1)));
  }

  private static Optional<AuthorizationQuestion> read(SentEnvelope sent, String text) {
    List<String> levels = new ArrayList<>();
    List<Asked.Service> services = new ArrayList<>();
    String trace = "";
    String member = "";
    String days = "";
    boolean aboveTheEvent = true;
    try {
      for (String line : text.split("~")) {
        String segment = line.strip();
        String[] parts = segment.split("\\*", -1);
        switch (parts[0]) {
          case "HL", "NM1", "TRN" -> {
            if (aboveTheEvent) {
              levels.add(segment);
            }
            if (segment.startsWith("NM1*IL*")) {
              member = parts[9];
            } else if (parts[0].equals("TRN")) {
              trace = parts[2];
            }
          }
          case "UM" -> aboveTheEvent = false;
          case "DTP" -> days = parts[3];
          case "SV1" -> services.add(service(parts, days));
          default -> {}
        }
      }
    } catch (ArrayIndexOutOfBoundsException | DateTimeException | NumberFormatException broken) {
      return Optional.empty();
    }
    Asked asked = new Asked(trace, member, services);
    return asked.isWhole()
        ? Optional.of(new AuthorizationQuestion(sent, levels, asked))
        : Optional.empty();
  }

  private static Asked.Service service(String[] parts, String days) {
    String[] range = days.split("-");
    return new Asked.Service(
        parts[1].split(":")[1],
        Integer.parseInt(parts[4]),
        LocalDate.parse(range[0], DAY),
        LocalDate.parse(range[range.length - 1], DAY));
  }

  @Override
  public String toString() {
    return "AuthorizationQuestion[" + asked.trace() + "]";
  }
}
