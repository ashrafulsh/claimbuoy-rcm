package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.Adjustment;
import io.claimbuoy.x12.X12Event.ProviderAdjustment;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitHeader;
import io.claimbuoy.x12.X12Event.RemitLine;
import io.claimbuoy.x12.X12Event.RemitProviderAdjustments;
import java.util.ArrayList;
import java.util.List;

final class RemitAssembler implements Assembler {
  private final X12Handler handler;
  private Segment payment;
  private Segment trace;
  private Segment payer;
  private Segment payee;
  private String payerCode = "";
  private boolean headerSent;
  private int position;
  private Segment claim;
  private Segment patient;
  private Segment insured;
  private final List<Adjustment> claimAdjustments = new ArrayList<>();
  private final List<RemitLine> lines = new ArrayList<>();
  private Segment service;
  private Segment serviceDate;
  private String lineId = "";
  private final List<Adjustment> lineAdjustments = new ArrayList<>();
  private final List<String> remarks = new ArrayList<>();

  RemitAssembler(X12Handler handler) {
    this.handler = handler;
  }

  @Override
  public void segment(String loop, Segment segment) {
    switch (segment.tag()) {
      case "BPR" -> payment = segment;
      case "TRN" -> trace = segment;
      case "N1" -> party(segment);
      case "LX" -> {
        flushClaim();
        header();
      }
      case "CLP" -> {
        flushClaim();
        claim = segment;
      }
      case "NM1" -> name(segment);
      case "CAS" -> adjustments(segment, service == null ? claimAdjustments : lineAdjustments);
      case "SVC" -> {
        flushLine();
        service = segment;
      }
      case "DTM" -> {
        if (service != null && (segment.is(1, "472") || segment.is(1, "150"))) {
          serviceDate = segment;
        }
      }
      case "REF" -> {
        if (service != null && segment.is(1, "6R")) {
          lineId = segment.text(2);
        } else if (payer != null && payee == null && segment.is(1, "2U")) {
          payerCode = segment.text(2);
        }
      }
      case "LQ" -> {
        if (service != null) {
          remarks.add(segment.text(2));
        }
      }
      case "PLB" -> {
        flushClaim();
        header();
        providerAdjustments(segment);
      }
      default -> {}
    }
  }

  @Override
  public void end() {
    flushClaim();
    header();
  }

  private void party(Segment segment) {
    if (segment.is(1, "PR")) {
      payer = segment;
    } else if (segment.is(1, "PE")) {
      payee = segment;
    }
  }

  private void name(Segment segment) {
    if (segment.is(1, "QC")) {
      patient = segment;
    } else if (segment.is(1, "IL")) {
      insured = segment;
    }
  }

  private void header() {
    if (headerSent || payment == null || trace == null || payer == null || payee == null) {
      return;
    }
    headerSent = true;
    if (!payment.is(3, "C")) {
      throw payment.wrong(3);
    }
    handler.on(
        new RemitHeader(
            payer.text(2),
            trace.text(3),
            payerCode,
            payee.text(2),
            payee.is(3, "XX") ? payee.text(4) : "",
            payment.cents(2),
            payment.text(4),
            trace.text(2),
            payment.date(16)));
  }

  private void adjustments(Segment segment, List<Adjustment> target) {
    for (int at = 2; at <= 17; at += 3) {
      if (segment.pair(at, at + 1)) {
        target.add(
            new Adjustment(
                segment.text(1), segment.text(at), segment.cents(at + 1), segment.count(at + 2)));
      } else if (!segment.text(at + 2).isEmpty()) {
        throw segment.wrong(at);
      }
    }
  }

  private void providerAdjustments(Segment segment) {
    List<ProviderAdjustment> entries = new ArrayList<>();
    for (int at = 3; at <= 13; at += 2) {
      if (segment.pair(at, at + 1)) {
        entries.add(
            new ProviderAdjustment(segment.text(at), segment.text(at, 2), segment.cents(at + 1)));
      }
    }
    handler.on(new RemitProviderAdjustments(segment.text(1), segment.date(2), entries));
  }

  private void flushLine() {
    if (service == null) {
      return;
    }
    Segment line = service;
    service = null;
    lines.add(
        new RemitLine(
            lineId,
            serviceDate == null ? null : serviceDate.date(2),
            line.text(1, 2),
            line.parts(1, 3, 6),
            line.cents(2),
            line.cents(3),
            line.count(5),
            lineAdjustments,
            remarks));
    lineId = "";
    serviceDate = null;
    lineAdjustments.clear();
    remarks.clear();
  }

  private void flushClaim() {
    if (claim == null) {
      return;
    }
    flushLine();
    Segment paid = claim;
    claim = null;
    Segment named = insured == null ? patient : insured;
    position++;
    handler.on(
        new RemitClaim(
            position,
            paid.text(1),
            paid.text(2),
            paid.cents(3),
            paid.cents(4),
            paid.cents(5),
            paid.text(7),
            paid.text(9),
            patient == null ? "" : patient.text(3),
            patient == null ? "" : patient.text(4),
            named == null ? "" : named.text(9),
            claimAdjustments,
            lines));
    patient = null;
    insured = null;
    claimAdjustments.clear();
    lines.clear();
  }
}
