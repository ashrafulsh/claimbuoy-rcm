package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.AuthorizationAnswer;
import io.claimbuoy.x12.X12Event.AuthorizationAsked;
import io.claimbuoy.x12.X12Event.Decision;
import io.claimbuoy.x12.X12Event.ServiceAnswer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class AuthorizationAssembler implements Assembler {
  private static final String EVENT = "EV";
  private static final String SERVICE = "SS";

  private final X12Handler handler;
  private final List<String> traces = new ArrayList<>();
  private final List<String> refusals = new ArrayList<>();
  private final List<String> messages = new ArrayList<>();
  private final List<ServiceAnswer> services = new ArrayList<>();
  private boolean asks;
  private String level = "";
  private Segment payer;
  private Segment provider;
  private Segment performer;
  private Segment subscriber;
  private Segment subscriberFacts;
  private Segment patient;
  private Segment patientFacts;
  private boolean urgent;
  private Segment event;
  private Decision decision;
  private Segment service;
  private Decision ofTheService;
  private LocalDate from;
  private LocalDate to;

  AuthorizationAssembler(X12Handler handler) {
    this.handler = handler;
  }

  @Override
  public void segment(String loop, Segment segment) {
    switch (segment.tag()) {
      case "BHT" -> asks = segment.is(2, "13");
      case "HL" -> level(segment);
      case "TRN" -> trace(segment);
      case "AAA" -> refusals.add(segment.text(3));
      case "UM" -> urgent = segment.is(6, "U");
      case "HCR" -> {
        Decision said = new Decision(segment.text(1), segment.text(2), segment.text(3));
        if (level.equals(SERVICE)) {
          ofTheService = said;
        } else {
          decision = said;
        }
      }
      case "DTP" -> days(segment);
      case "SV1" -> service = segment;
      case "MSG" -> messages.add(segment.text(1));
      case "NM1" -> name(segment);
      case "DMG" -> {
        if (patient == null) {
          subscriberFacts = segment;
        } else {
          patientFacts = segment;
        }
      }
      default -> {}
    }
  }

  @Override
  public void end() {
    endService();
    if (event != null || !refusals.isEmpty()) {
      flush();
    }
  }

  private void level(Segment segment) {
    endService();
    level = segment.text(3);
    if (level.equals(SERVICE)) {
      return;
    }
    if (event != null) {
      flush();
    }
    event = level.equals(EVENT) ? segment : null;
    if (level.equals("22")) {
      subscriber = null;
      subscriberFacts = null;
    }
    if (event == null) {
      patient = null;
      patientFacts = null;
    }
  }

  private void trace(Segment segment) {
    if (level.equals(EVENT) && segment.is(1, asks ? "1" : "2")) {
      traces.add(segment.text(2));
    }
  }

  private void days(Segment segment) {
    if (segment.is(2, "RD8") != segment.text(3).contains("-")) {
      throw segment.wrong(3);
    }
    if (level.equals(SERVICE) && segment.is(1, "472")) {
      from = segment.from(3);
      to = segment.to(3);
    }
  }

  private void name(Segment segment) {
    switch (segment.text(1)) {
      case "X3" -> payer = segment;
      case "1P" -> provider = segment;
      case "SJ" -> performer = segment;
      case "IL" -> subscriber = segment;
      case "QC" -> patient = segment;
      default -> {}
    }
  }

  private void endService() {
    if (level.equals(SERVICE)) {
      services.add(
          new ServiceAnswer(
              service == null ? "" : service.text(1, 2),
              service == null || service.text(4).isEmpty() ? null : service.number(4),
              from,
              to,
              ofTheService));
    }
    service = null;
    ofTheService = null;
    from = null;
    to = null;
  }

  private void flush() {
    handler.on(
        asks && event != null
            ? asked()
            : new AuthorizationAnswer(traces, decision, refusals, messages, services));
    traces.clear();
    refusals.clear();
    messages.clear();
    services.clear();
    decision = null;
    performer = null;
    urgent = false;
    event = null;
  }

  private AuthorizationAsked asked() {
    if (payer == null || provider == null || subscriber == null || performer == null) {
      throw event.wrong(1);
    }
    if (services.stream().anyMatch(one -> one.units() == null || one.from() == null)) {
      throw event.wrong(1);
    }
    return new AuthorizationAsked(
        new AuthorizationRequest(
            payer.text(3),
            payer.text(9),
            provider.text(3),
            provider.text(9),
            new AuthorizationRequest.Performer(
                performer.text(3), performer.text(4), performer.text(9)),
            traces.isEmpty() ? "" : traces.getFirst(),
            subscriber.text(9),
            Segment.person(subscriber, subscriberFacts),
            patient == null ? null : Segment.person(patient, patientFacts),
            urgent,
            services.stream()
                .map(
                    one ->
                        new AuthorizationRequest.Service(
                            one.code(), one.units(), one.from(), one.to()))
                .toList()));
  }
}
