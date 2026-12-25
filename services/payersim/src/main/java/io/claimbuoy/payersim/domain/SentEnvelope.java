package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

public record SentEnvelope(
    String sender,
    String receiver,
    String date,
    String time,
    int controlNumber,
    boolean asksForAnswer,
    List<Group> groups) {

  public record Group(String type, int controlNumber, List<Set> sets) {
    public Group {
      sets = List.copyOf(sets);
    }
  }

  public record Set(String type, String controlNumber) {}

  private static final int LENGTH = 106;

  public SentEnvelope {
    groups = List.copyOf(groups);
  }

  public static Optional<SentEnvelope> read(byte[] body) {
    if (body.length < LENGTH || !new String(body, 0, 3, ISO_8859_1).equals("ISA")) {
      return Optional.empty();
    }
    String text = new String(body, ISO_8859_1);
    String elements = quoted(text.charAt(3));
    String[] segments = text.split(quoted(text.charAt(LENGTH - 1)));
    String[] head = segments[0].split(elements, -1);
    if (head.length != 17 || !head[13].matches("[0-9]{9}")) {
      return Optional.empty();
    }
    try {
      return Optional.of(
          new SentEnvelope(
              head[6].strip(),
              head[8].strip(),
              head[9],
              head[10],
              Integer.parseInt(head[13]),
              head[14].equals("1"),
              groups(segments, elements)));
    } catch (IllegalArgumentException | IndexOutOfBoundsException broken) {
      return Optional.empty();
    }
  }

  private static List<Group> groups(String[] segments, String elements) {
    List<Group> groups = new ArrayList<>();
    List<Set> sets = new ArrayList<>();
    String[] group = null;
    for (String segment : Arrays.asList(segments)) {
      String[] parts = segment.strip().split(elements, -1);
      switch (parts[0]) {
        case "GS" -> group = parts;
        case "ST" -> sets.add(new Set(parts[1], parts[2]));
        case "GE" -> {
          groups.add(new Group(group[1], Integer.parseInt(group[6]), sets));
          sets.clear();
        }
        default -> {}
      }
    }
    return groups;
  }

  private static String quoted(char separator) {
    return Pattern.quote(String.valueOf(separator));
  }
}
