package io.claimbuoy.x12;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class SegmentWriter {
  static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("uuMMdd", Locale.ROOT);
  static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuuMMdd", Locale.ROOT);
  static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmm", Locale.ROOT);

  private static final int MOST_NUMBER = 999_999_999;

  private final OutputStream out;
  private int segments;

  SegmentWriter(OutputStream out) {
    this.out = out;
  }

  static String control(String field, int number) {
    return String.format(Locale.ROOT, "%09d", number(field, number, 1));
  }

  static int number(String field, int number, int least) {
    if (number < least || number > MOST_NUMBER) {
      throw new ContentException(field, ContentException.Code.NUMBER);
    }
    return number;
  }

  static String composite(String... parts) {
    int last = parts.length;
    while (last > 0 && parts[last - 1].isEmpty()) {
      last--;
    }
    return String.join(":", java.util.Arrays.copyOf(parts, last));
  }

  void segment(String tag, String... elements) throws IOException {
    int last = elements.length;
    while (last > 0 && elements[last - 1].isEmpty()) {
      last--;
    }
    StringBuilder text = new StringBuilder(tag);
    for (int i = 0; i < last; i++) {
      text.append('*').append(elements[i]);
    }
    text.append('~');
    out.write(text.toString().getBytes(StandardCharsets.US_ASCII));
    segments++;
  }

  void startInterchange(Envelope envelope) throws IOException {
    segment(
        "ISA",
        "00",
        " ".repeat(10),
        "00",
        " ".repeat(10),
        "ZZ",
        fixed("envelope.senderId", envelope.senderId()),
        "ZZ",
        fixed("envelope.receiverId", envelope.receiverId()),
        SHORT_DATE.format(envelope.createdAt()),
        TIME.format(envelope.createdAt()),
        "^",
        "00501",
        control("envelope.controlNumber", envelope.controlNumber()),
        envelope.answerRequested() ? "1" : "0",
        "T",
        ":");
  }

  void endInterchange(Envelope envelope, int groups) throws IOException {
    segment(
        "IEA",
        Integer.toString(groups),
        control("envelope.controlNumber", envelope.controlNumber()));
  }

  void startGroup(String kind, Envelope envelope, int groupControl, String version)
      throws IOException {
    segment(
        "GS",
        kind,
        Characters.required("envelope.senderId", envelope.senderId(), 2, 15),
        Characters.required("envelope.receiverId", envelope.receiverId(), 2, 15),
        DATE.format(envelope.createdAt()),
        TIME.format(envelope.createdAt()),
        Integer.toString(number("groupControl", groupControl, 1)),
        "X",
        version);
  }

  void startTransaction(String type, String setControl, String version) throws IOException {
    segments = 0;
    segment("ST", type, setControl, version);
  }

  void endTransaction(String setControl) throws IOException {
    segment("SE", Integer.toString(segments + 1), setControl);
  }

  void organisation(String role, String name, String qualifier, String identifier)
      throws IOException {
    segment("NM1", role, "2", name, "", "", "", "", qualifier, identifier);
  }

  void person(String field, String role, Claim.Person person, String qualifier, String identifier)
      throws IOException {
    name(field, role, person, qualifier, identifier);
    birth(field, person);
  }

  void name(String field, String role, Claim.Person person, String qualifier, String identifier)
      throws IOException {
    segment(
        "NM1",
        role,
        "1",
        Characters.required(field + ".lastName", person.lastName(), 1, 60),
        Characters.optional(field + ".firstName", person.firstName(), 1, 35),
        Characters.optional(field + ".middleName", person.middleName(), 1, 25),
        "",
        "",
        qualifier,
        identifier);
  }

  void birth(String field, Claim.Person person) throws IOException {
    if (person.birthDate() != null) {
      segment(
          "DMG",
          "D8",
          date(field + ".birthDate", person.birthDate()),
          Characters.optional(field + ".sex", person.sex(), 1, 1));
    }
  }

  static String date(String field, LocalDate date) {
    if (date == null) {
      throw new ContentException(field, ContentException.Code.EMPTY);
    }
    return DATE.format(date);
  }

  private static String fixed(String field, String value) {
    String text = Characters.required(field, value, 2, 15);
    return text + " ".repeat(15 - text.length());
  }
}
