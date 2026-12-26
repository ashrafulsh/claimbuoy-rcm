package io.claimbuoy.x12;

import java.io.IOException;
import java.io.OutputStream;

public final class StatusFileWriter {
  private static final String ONLY_SET = "0001";

  public void write(OutputStream out, Envelope envelope, StatusQuestion question)
      throws IOException {
    send(new SegmentWriter(OutputStream.nullOutputStream()), envelope, question);
    send(new SegmentWriter(out), envelope, question);
  }

  private static void send(SegmentWriter writer, Envelope envelope, StatusQuestion question)
      throws IOException {
    String version = SchemaPack.STATUS_QUESTION.gs08();
    String trace = Characters.required("trace", question.trace(), 1, 50);
    String provider = Characters.required("providerName", question.providerName(), 1, 60);
    boolean dependent = question.patient() != null;
    writer.startInterchange(envelope);
    writer.startGroup("HR", envelope, envelope.controlNumber(), version);
    writer.startTransaction("276", ONLY_SET, version);
    writer.segment(
        "BHT",
        "0010",
        "13",
        trace,
        SegmentWriter.DATE.format(envelope.createdAt()),
        SegmentWriter.TIME.format(envelope.createdAt()));
    writer.segment("HL", "1", "", "20", "1");
    writer.organisation(
        "PR",
        Characters.required("payerName", question.payerName(), 1, 60),
        "PI",
        Characters.required("payerId", question.payerId(), 2, 80));
    writer.segment("HL", "2", "1", "21", "1");
    writer.organisation("41", provider, "46", envelope.senderId());
    writer.segment("HL", "3", "2", "19", "1");
    writer.organisation("1P", provider, "XX", Characters.required("npi", question.npi(), 10, 10));
    writer.segment("HL", "4", "3", "22", dependent ? "1" : "0");
    writer.birth("subscriber", question.subscriber());
    writer.name(
        "subscriber",
        "IL",
        question.subscriber(),
        "MI",
        Characters.required("memberId", question.memberId(), 2, 80));
    if (dependent) {
      writer.segment("HL", "5", "4", "23", "0");
      writer.birth("patient", question.patient());
      writer.name("patient", "QC", question.patient(), "", "");
    }
    writer.segment("TRN", "1", trace);
    String known = Characters.optional("payerClaimNumber", question.payerClaimNumber(), 1, 50);
    if (!known.isEmpty()) {
      writer.segment("REF", "1K", known);
    }
    writer.segment(
        "REF",
        "EJ",
        Characters.required("patientControlNumber", question.patientControlNumber(), 1, 38));
    writer.segment("AMT", "T3", Cents.format(question.chargeCents()));
    String first = SegmentWriter.date("firstDay", question.firstDay());
    String last = SegmentWriter.date("lastDay", question.lastDay());
    boolean isOneDay = first.equals(last);
    writer.segment("DTP", "472", isOneDay ? "D8" : "RD8", isOneDay ? first : first + "-" + last);
    writer.endTransaction(ONLY_SET);
    writer.segment("GE", "1", Integer.toString(envelope.controlNumber()));
    writer.endInterchange(envelope, 1);
  }
}
