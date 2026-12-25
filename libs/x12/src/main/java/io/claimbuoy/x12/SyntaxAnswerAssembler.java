package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.AckGroup;
import io.claimbuoy.x12.X12Event.AckIssue;
import io.claimbuoy.x12.X12Event.AckTransaction;
import java.util.ArrayList;
import java.util.List;

final class SyntaxAnswerAssembler implements Assembler {
  private static final int MOST_ISSUES = 100;

  private final X12Handler handler;
  private final List<AckIssue> issues = new ArrayList<>();
  private int groupControl;
  private Segment transaction;
  private Segment segmentError;
  private boolean elementSeen;

  SyntaxAnswerAssembler(X12Handler handler) {
    this.handler = handler;
  }

  @Override
  public void segment(String loop, Segment segment) {
    switch (segment.tag()) {
      case "AK1" -> groupControl = segment.number(2);
      case "AK2" -> transaction = segment;
      case "IK3" -> {
        flushSegmentError();
        segmentError = segment;
        elementSeen = false;
      }
      case "IK4" -> {
        elementSeen = true;
        note(segment.text(3), segment.number(1), segment.number(1, 2));
      }
      case "IK5" -> {
        flushSegmentError();
        handler.on(
            new AckTransaction(
                groupControl,
                transaction.text(1),
                transaction.text(2),
                segment.text(1),
                segment.texts(2, 6),
                issues));
        issues.clear();
      }
      case "AK9" ->
          handler.on(
              new AckGroup(
                  groupControl,
                  segment.text(1),
                  segment.number(2),
                  segment.number(3),
                  segment.number(4),
                  segment.texts(5, 9)));
      default -> {}
    }
  }

  @Override
  public void end() {}

  private void flushSegmentError() {
    if (segmentError != null && !elementSeen) {
      note(segmentError.text(4), 0, 0);
    }
    segmentError = null;
  }

  private void note(String code, int element, int part) {
    if (issues.size() < MOST_ISSUES) {
      issues.add(
          new AckIssue(
              segmentError.text(1),
              segmentError.number(2),
              segmentError.text(3),
              code,
              element,
              part));
    }
  }
}
