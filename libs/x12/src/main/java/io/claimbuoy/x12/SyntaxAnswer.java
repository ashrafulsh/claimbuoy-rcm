package io.claimbuoy.x12;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

public record SyntaxAnswer(String kind, int groupControl, String version, List<Set> sets) {

  public record Set(String type, String setControl, boolean accepted) {}

  private static final String ANSWER = "005010X231A1";

  public SyntaxAnswer {
    sets = List.copyOf(sets);
  }

  public static void write(
      OutputStream out,
      Envelope envelope,
      int groupControl,
      int firstSetControl,
      List<SyntaxAnswer> answers)
      throws IOException {
    SegmentWriter writer = new SegmentWriter(out);
    writer.startInterchange(envelope);
    writer.startGroup("FA", envelope, groupControl, ANSWER);
    int set = firstSetControl;
    for (SyntaxAnswer answer : answers) {
      answer.write(writer, SegmentWriter.control("setControl", set++));
    }
    writer.segment("GE", String.valueOf(answers.size()), String.valueOf(groupControl));
    writer.endInterchange(envelope, 1);
  }

  private void write(SegmentWriter writer, String control) throws IOException {
    String about = Characters.required("answer.version", version, 1, 12);
    writer.startTransaction("999", control, ANSWER);
    writer.segment(
        "AK1",
        Characters.required("answer.kind", kind, 2, 2),
        String.valueOf(SegmentWriter.number("answer.groupControl", groupControl, 1)),
        about);
    long accepted = sets.stream().filter(Set::accepted).count();
    for (Set set : sets) {
      writer.segment(
          "AK2",
          Characters.required("answer.type", set.type(), 3, 3),
          Characters.required("answer.setControl", set.setControl(), 4, 9),
          about);
      writer.segment("IK5", set.accepted() ? "A" : "R", set.accepted() ? "" : "5");
    }
    writer.segment(
        "AK9",
        accepted == sets.size() ? "A" : accepted == 0 ? "R" : "P",
        String.valueOf(sets.size()),
        String.valueOf(sets.size()),
        String.valueOf(accepted));
    writer.endTransaction(control);
  }
}
