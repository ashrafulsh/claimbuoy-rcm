package io.claimbuoy.x12;

import java.time.LocalDate;

final class EligibilityQuestionAssembler implements Assembler {
  private final X12Handler handler;
  private Segment payer;
  private Segment provider;
  private Segment subscriber;
  private Segment subscriberFacts;
  private Segment patient;
  private Segment patientFacts;
  private String trace = "";
  private LocalDate onDate;

  EligibilityQuestionAssembler(X12Handler handler) {
    this.handler = handler;
  }

  @Override
  public void segment(String loop, Segment segment) {
    switch (segment.tag()) {
      case "HL" -> {
        if (segment.is(3, "22")) {
          subscriber = null;
          patient = null;
          patientFacts = null;
          subscriberFacts = null;
        } else if (segment.is(3, "23")) {
          patient = null;
          patientFacts = null;
        }
        trace = "";
        onDate = null;
      }
      case "TRN" -> trace = segment.text(2);
      case "NM1" -> name(segment);
      case "DMG" -> {
        if (patient == null) {
          subscriberFacts = segment;
        } else {
          patientFacts = segment;
        }
      }
      case "DTP" -> onDate = segment.is(1, "291") ? segment.date(3) : onDate;
      case "EQ" -> ask(segment);
      default -> {}
    }
  }

  @Override
  public void end() {}

  private void name(Segment segment) {
    switch (segment.text(1)) {
      case "PR" -> payer = segment;
      case "1P" -> provider = segment;
      case "IL" -> subscriber = segment;
      case "03" -> patient = segment;
      default -> {}
    }
  }

  private void ask(Segment segment) {
    if (payer == null || provider == null || subscriber == null) {
      throw segment.wrong(1);
    }
    handler.on(
        new X12Event.EligibilityAsked(
            new EligibilityQuestion(
                payer.text(3),
                payer.text(9),
                provider.text(3),
                provider.text(9),
                trace,
                subscriber.text(9),
                person(subscriber, subscriberFacts),
                patient == null ? null : person(patient, patientFacts),
                segment.text(1),
                onDate)));
  }

  private static Claim.Person person(Segment name, Segment facts) {
    return new Claim.Person(
        name.text(3),
        name.text(4),
        name.text(5),
        facts == null ? null : facts.date(2),
        facts == null ? "" : facts.text(3),
        null);
  }
}
