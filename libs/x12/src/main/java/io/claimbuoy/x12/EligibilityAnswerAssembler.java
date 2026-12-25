package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.Benefit;
import io.claimbuoy.x12.X12Event.EligibilityAnswer;
import io.claimbuoy.x12.X12Event.Period;
import java.util.ArrayList;
import java.util.List;

final class EligibilityAnswerAssembler implements Assembler {
  private final X12Handler handler;
  private final List<String> traces = new ArrayList<>();
  private final List<String> refusals = new ArrayList<>();
  private final List<Period> periods = new ArrayList<>();
  private final List<Benefit> benefits = new ArrayList<>();
  private final List<Period> benefitPeriods = new ArrayList<>();
  private final List<String> messages = new ArrayList<>();
  private String level = "";
  private String memberId = "";
  private Segment benefit;

  EligibilityAnswerAssembler(X12Handler handler) {
    this.handler = handler;
  }

  @Override
  public void segment(String loop, Segment segment) {
    switch (segment.tag()) {
      case "HL" -> {
        flush();
        level = segment.text(3);
        if (!level.equals("23")) {
          memberId = "";
        }
      }
      case "TRN" -> {
        if (segment.is(1, "2")) {
          traces.add(segment.text(2));
        }
      }
      case "AAA" -> refusals.add(segment.text(3));
      case "NM1" -> {
        if (benefit == null && segment.is(1, "IL") && segment.is(8, "MI")) {
          memberId = segment.text(9);
        }
      }
      case "DTP" -> (benefit == null ? periods : benefitPeriods).add(period(segment));
      case "EB" -> {
        endBenefit();
        benefit = segment;
      }
      case "MSG" -> messages.add(segment.text(1));
      default -> {}
    }
  }

  @Override
  public void end() {
    flush();
  }

  private static Period period(Segment segment) {
    if (segment.is(2, "RD8") != segment.text(3).contains("-")) {
      throw segment.wrong(3);
    }
    return new Period(segment.text(1), segment.from(3), segment.to(3));
  }

  private void endBenefit() {
    if (benefit != null) {
      benefits.add(
          new Benefit(
              benefit.text(1),
              benefit.text(2),
              benefit.all(3),
              benefit.text(6),
              benefit.text(7).isEmpty() ? null : benefit.cents(7),
              benefit.share(8),
              benefit.text(12),
              benefit.text(13, 2),
              benefitPeriods,
              messages));
    }
    benefit = null;
    benefitPeriods.clear();
    messages.clear();
  }

  private void flush() {
    endBenefit();
    if (!traces.isEmpty() || !refusals.isEmpty() || !benefits.isEmpty()) {
      handler.on(new EligibilityAnswer(level, traces, memberId, periods, refusals, benefits));
    }
    traces.clear();
    refusals.clear();
    periods.clear();
    benefits.clear();
  }
}
