package io.claimbuoy.x12;

import java.time.LocalDate;

final class StatusQuestionAssembler implements Assembler {
  private final X12Handler handler;
  private Segment payer;
  private Segment provider;
  private Segment subscriber;
  private Segment subscriberFacts;
  private Segment patient;
  private Segment patientFacts;
  private boolean isDependent;
  private Segment trace;
  private String payerClaimNumber = "";
  private String patientControlNumber = "";
  private long charge;
  private LocalDate firstDay;
  private LocalDate lastDay;

  StatusQuestionAssembler(X12Handler handler) {
    this.handler = handler;
  }

  @Override
  public void segment(String loop, Segment segment) {
    switch (segment.tag()) {
      case "HL" -> level(segment);
      case "DMG" -> {
        if (isDependent) {
          patientFacts = segment;
        } else {
          subscriberFacts = segment;
        }
      }
      case "NM1" -> name(segment);
      case "TRN" -> {
        flush();
        trace = segment;
      }
      case "REF" -> {
        if (segment.is(1, "1K")) {
          payerClaimNumber = segment.text(2);
        } else if (segment.is(1, "EJ")) {
          patientControlNumber = segment.text(2);
        }
      }
      case "AMT" -> charge = segment.cents(2);
      case "DTP" -> {
        if (firstDay == null && segment.is(1, "472")) {
          firstDay = segment.from(3);
          lastDay = segment.to(3);
        }
      }
      default -> {}
    }
  }

  @Override
  public void end() {
    flush();
  }

  private void level(Segment segment) {
    flush();
    isDependent = segment.is(3, "23");
    patient = null;
    patientFacts = null;
    if (!isDependent) {
      subscriber = null;
      subscriberFacts = null;
    }
  }

  private void name(Segment segment) {
    switch (segment.text(1)) {
      case "PR" -> payer = segment;
      case "1P" -> provider = segment;
      case "IL" -> subscriber = segment;
      case "QC" -> patient = segment;
      default -> {}
    }
  }

  private void flush() {
    if (trace == null) {
      return;
    }
    if (payer == null || provider == null || subscriber == null) {
      throw trace.wrong(1);
    }
    handler.on(
        new X12Event.StatusAsked(
            new StatusQuestion(
                payer.text(3),
                payer.text(9),
                provider.text(3),
                provider.text(9),
                trace.text(2),
                patientControlNumber,
                payerClaimNumber,
                subscriber.text(9),
                Segment.person(subscriber, subscriberFacts),
                patient == null ? null : Segment.person(patient, patientFacts),
                charge,
                firstDay,
                lastDay)));
    trace = null;
    payerClaimNumber = "";
    patientControlNumber = "";
    charge = 0;
    firstDay = null;
    lastDay = null;
  }
}
