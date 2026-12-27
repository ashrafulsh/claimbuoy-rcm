package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public record Bill(
    String pcn,
    String memberId,
    String lastName,
    String firstName,
    String order,
    String payer,
    String payerName,
    String npi,
    String practice,
    List<Line> lines) {

  public record Line(
      String code,
      List<String> modifiers,
      long chargeCents,
      int units,
      String day,
      String reference) {
    public Line {
      modifiers = List.copyOf(modifiers);
    }
  }

  private static final int ELEMENTS = 3;
  private static final int COMPONENTS = 104;
  private static final int SEGMENTS = 105;

  public Bill {
    lines = List.copyOf(lines);
  }

  public long chargeCents() {
    return lines.stream().mapToLong(Line::chargeCents).sum();
  }

  public static List<Bill> read(byte[] body) {
    String text = new String(body, ISO_8859_1);
    String elements = quoted(text.charAt(ELEMENTS));
    String components = quoted(text.charAt(COMPONENTS));
    List<Bill> bills = new ArrayList<>();
    String[] practice = {};
    String[] insured = {};
    String[] payer = {};
    String[] order = {};
    String pcn = "";
    List<Line> lines = new ArrayList<>();
    for (String segment : text.split(quoted(text.charAt(SEGMENTS)))) {
      String[] parts = segment.strip().split(elements, -1);
      switch (parts[0] + "*" + at(parts, 1)) {
        case "NM1*85" -> practice = parts;
        case "NM1*IL" -> insured = parts;
        case "NM1*PR" -> payer = parts;
        case "DTP*472" -> last(lines, at(parts, 3), null);
        case "REF*6R" -> last(lines, null, at(parts, 2));
        default -> {
          switch (parts[0]) {
            case "SBR" -> order = parts;
            case "CLM" -> pcn = at(parts, 1);
            case "SV1" -> lines.add(line(parts, components));
            case "HL", "SE" -> {
              keep(bills, new Head(pcn, insured, order, payer, practice), lines);
              pcn = "";
            }
            default -> {}
          }
        }
      }
    }
    return bills;
  }

  private record Head(
      String pcn, String[] insured, String[] order, String[] payer, String[] practice) {}

  private static void keep(List<Bill> bills, Head head, List<Line> lines) {
    if (!head.pcn().isEmpty() && !lines.isEmpty()) {
      bills.add(
          new Bill(
              head.pcn(),
              at(head.insured(), 9),
              at(head.insured(), 3),
              at(head.insured(), 4),
              at(head.order(), 1),
              at(head.payer(), 9),
              at(head.payer(), 3),
              at(head.practice(), 9),
              at(head.practice(), 3),
              lines));
    }
    lines.clear();
  }

  private static Line line(String[] parts, String components) {
    String[] service = at(parts, 1).split(components, -1);
    List<String> modifiers =
        service.length > 2 ? List.of(service).subList(2, Math.min(service.length, 6)) : List.of();
    return new Line(
        at(service, 1),
        modifiers.stream().filter(one -> !one.isEmpty()).toList(),
        new BigDecimal(at(parts, 2)).movePointRight(2).longValueExact(),
        Integer.parseInt(at(parts, 4)),
        "",
        "");
  }

  private static void last(List<Line> lines, String day, String reference) {
    if (!lines.isEmpty()) {
      Line line = lines.removeLast();
      lines.add(
          new Line(
              line.code(),
              line.modifiers(),
              line.chargeCents(),
              line.units(),
              day == null ? line.day() : day,
              reference == null ? line.reference() : reference));
    }
  }

  private static String at(String[] parts, int place) {
    return parts.length > place ? parts[place] : "";
  }

  private static String quoted(char separator) {
    return Pattern.quote(String.valueOf(separator));
  }

  @Override
  public String toString() {
    return "Bill[" + pcn + "]";
  }
}
