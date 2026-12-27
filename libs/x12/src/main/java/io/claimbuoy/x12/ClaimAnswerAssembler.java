package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.AckClaim;
import io.claimbuoy.x12.X12Event.ClaimStatus;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class ClaimAnswerAssembler implements Assembler {
  interface Told {
    void on(AckClaim answer, String patientControlNumber, long paidCents);
  }

  private final Told told;
  private final List<ClaimStatus> statuses = new ArrayList<>();
  private final List<Segment> pendingLine = new ArrayList<>();
  private String payerId = "";
  private String level = "";
  private Segment trace;
  private boolean answered;
  private LocalDate date;
  private long charge;
  private long paid;
  private String patientControlNumber = "";
  private String payerClaimNumber = "";
  private boolean inLine;
  private String lineId = "";

  ClaimAnswerAssembler(Told told) {
    this.told = told;
  }

  @Override
  public void segment(String loop, Segment segment) {
    switch (segment.tag()) {
      case "HL" -> {
        flush();
        level = segment.text(3);
      }
      case "NM1" -> {
        if (level.equals("20")) {
          payerId = segment.text(9);
        }
      }
      case "TRN" -> {
        flush();
        trace = segment;
      }
      case "STC" -> status(segment);
      case "REF" -> {
        if (inLine && segment.is(1, "FJ")) {
          lineId = segment.text(2);
        } else if (!inLine && segment.is(1, "1K")) {
          payerClaimNumber = segment.text(2);
        } else if (!inLine && segment.is(1, "EJ")) {
          patientControlNumber = segment.text(2);
        }
      }
      case "SVC" -> {
        flushLine();
        inLine = true;
      }
      default -> {}
    }
  }

  @Override
  public void end() {
    flush();
  }

  private void status(Segment segment) {
    if (inLine) {
      pendingLine.add(segment);
      return;
    }
    if (!answered) {
      answered = true;
      date = segment.date(2);
      charge = segment.cents(4);
      paid = segment.cents(5);
    }
    add(segment, "");
  }

  private void add(Segment segment, String line) {
    for (int at : new int[] {1, 10, 11}) {
      if (!segment.text(at).isEmpty()) {
        statuses.add(
            new ClaimStatus(segment.text(at), segment.text(at, 2), segment.text(at, 3), line));
      }
    }
  }

  private void flushLine() {
    for (Segment segment : pendingLine) {
      add(segment, lineId);
    }
    pendingLine.clear();
    lineId = "";
    inLine = false;
  }

  private void flush() {
    if (trace == null) {
      return;
    }
    flushLine();
    told.on(
        new AckClaim(payerId, level, trace.text(2), date, payerClaimNumber, charge, statuses),
        patientControlNumber,
        paid);
    trace = null;
    answered = false;
    date = null;
    charge = 0;
    paid = 0;
    patientControlNumber = "";
    payerClaimNumber = "";
    statuses.clear();
  }
}
