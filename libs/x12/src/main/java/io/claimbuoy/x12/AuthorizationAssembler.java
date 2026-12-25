package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.AuthorizationAnswer;
import io.claimbuoy.x12.X12Event.AuthorizationAsked;
import io.claimbuoy.x12.X12Event.Decision;
import io.claimbuoy.x12.X12Event.ServiceAnswer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Stream;

final class AuthorizationAssembler implements Assembler {
  private static final String EVENT = "EV";
  private static final String SERVICE = "SS";
  private static final String SERVICED = "472";
  private static final String CERTIFIED_FROM = "007";
  private static final String CERTIFIED_TO = "036";
  private static final int MOST = 100;

  private static final class Period {
    private LocalDate from;
    private LocalDate to;
  }

  private final X12Handler handler;
  private final List<String> traces = new ArrayList<>();
  private final NavigableMap<String, List<String>> refusals = new TreeMap<>();
  private final NavigableMap<String, List<String>> messages = new TreeMap<>();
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
  private Period days = new Period();
  private Period certified = new Period();
  private Period wholeCertified = new Period();
  private boolean isUntold;

  AuthorizationAssembler(X12Handler handler) {
    this.handler = handler;
  }

  @Override
  public void segment(String loop, Segment segment) {
    switch (segment.tag()) {
      case "BHT" -> asks = segment.is(2, "13");
      case "HL" -> level(segment);
      case "TRN" -> trace(segment);
      case "AAA" -> {
        keep(refusals, segment.text(3));
        isUntold = true;
      }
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
      case "MSG" -> keep(messages, segment.text(1));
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
    close();
  }

  private void keep(NavigableMap<String, List<String>> kept, String text) {
    List<String> ofTheLevel = kept.computeIfAbsent(level, ignored -> new ArrayList<>());
    if (ofTheLevel.size() < MOST) {
      ofTheLevel.add(text);
    }
  }

  private static List<String> all(NavigableMap<String, List<String>> kept) {
    return kept.values().stream().flatMap(List::stream).limit(MOST).toList();
  }

  private void level(Segment segment) {
    endService();
    String before = level;
    level = segment.text(3);
    if (level.equals(SERVICE)) {
      return;
    }
    if (level.compareTo(before) <= 0) {
      close();
    }
    refusals.tailMap(level, true).clear();
    messages.tailMap(level, true).clear();
    decision = null;
    urgent = false;
    wholeCertified = new Period();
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
    boolean isRange = segment.is(2, "RD8");
    Period ofTheLevel = level.equals(SERVICE) ? certified : wholeCertified;
    switch (segment.text(1)) {
      case SERVICED -> {
        if (level.equals(SERVICE)) {
          days.from = segment.from(3);
          days.to = segment.to(3);
        }
      }
      case CERTIFIED_FROM -> {
        ofTheLevel.from = segment.from(3);
        ofTheLevel.to = isRange ? segment.to(3) : ofTheLevel.to;
      }
      case CERTIFIED_TO -> ofTheLevel.to = segment.to(3);
      default -> {}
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
    if (level.equals(SERVICE) && services.size() == MOST && asks) {
      throw event.wrong(1);
    }
    if (level.equals(SERVICE) && services.size() < MOST) {
      services.add(
          new ServiceAnswer(
              service == null ? "" : service.text(1, 2),
              service == null || service.text(4).isEmpty() ? null : service.number(4),
              firstKnown(certified.from, wholeCertified.from, days.from),
              firstKnown(certified.to, wholeCertified.to, days.to),
              ofTheService));
    }
    service = null;
    ofTheService = null;
    days = new Period();
    certified = new Period();
  }

  private static LocalDate firstKnown(LocalDate... days) {
    return Stream.of(days).filter(Objects::nonNull).findFirst().orElse(null);
  }

  private void close() {
    if (event != null || isUntold) {
      flush();
    }
  }

  private void flush() {
    handler.on(
        asks && event != null
            ? asked()
            : new AuthorizationAnswer(
                traces,
                decision,
                all(refusals),
                all(messages),
                services,
                wholeCertified.from,
                wholeCertified.to));
    traces.clear();
    services.clear();
    performer = null;
    event = null;
    isUntold = false;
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
