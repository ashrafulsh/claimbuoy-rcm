package io.claimbuoy.x12;

import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDate;
import java.time.LocalTime;

public record TaOne(int controlNumber, LocalDate date, LocalTime time, String code, String note)
    implements X12Event {

  static TaOne read(Segment segment) {
    return new TaOne(
        segment.number(1), segment.shortDate(2), segment.time(3), segment.text(4), segment.text(5));
  }

  public static void write(OutputStream out, Envelope envelope, TaOne answer) throws IOException {
    String[] elements = {
      "%09d".formatted(SegmentWriter.number("answer.controlNumber", answer.controlNumber(), 0)),
      SegmentWriter.SHORT_DATE.format(answer.date()),
      SegmentWriter.TIME.format(answer.time()),
      Characters.required("answer.code", answer.code(), 1, 1),
      Characters.required("answer.note", answer.note(), 3, 3)
    };
    SegmentWriter writer = new SegmentWriter(out);
    writer.startInterchange(envelope);
    writer.segment("TA1", elements);
    writer.endInterchange(envelope, 0);
  }
}
