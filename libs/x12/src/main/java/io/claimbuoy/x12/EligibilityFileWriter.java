package io.claimbuoy.x12;

import java.io.IOException;
import java.io.OutputStream;

public final class EligibilityFileWriter {
  private static final String ONLY_SET = "0001";

  public void write(OutputStream out, Envelope envelope, EligibilityQuestion question)
      throws IOException {
    send(new SegmentWriter(OutputStream.nullOutputStream()), envelope, question);
    send(new SegmentWriter(out), envelope, question);
  }

  private static void send(SegmentWriter writer, Envelope envelope, EligibilityQuestion question)
      throws IOException {
    String version = SchemaPack.ELIGIBILITY_QUESTION.gs08();
    String trace = Characters.required("trace", question.trace(), 1, 50);
    String npi = Characters.required("npi", question.npi(), 10, 10);
    boolean dependent = question.patient() != null;
    writer.startInterchange(envelope);
    writer.startGroup("HS", envelope, envelope.controlNumber(), version);
    writer.startTransaction("270", ONLY_SET, version);
    writer.segment(
        "BHT",
        "0022",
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
    writer.organisation(
        "1P", Characters.required("providerName", question.providerName(), 1, 60), "XX", npi);
    writer.segment("HL", "3", "2", "22", dependent ? "1" : "0");
    if (!dependent) {
      writer.segment("TRN", "1", trace, npi);
    }
    writer.person(
        "subscriber",
        "IL",
        question.subscriber(),
        "MI",
        Characters.required("memberId", question.memberId(), 2, 80));
    if (dependent) {
      writer.segment("HL", "4", "3", "23", "0");
      writer.segment("TRN", "1", trace, npi);
      writer.person("patient", "03", question.patient(), "", "");
    }
    writer.segment("DTP", "291", "D8", SegmentWriter.date("onDate", question.onDate()));
    writer.segment("EQ", Characters.required("serviceType", question.serviceType(), 1, 2));
    writer.endTransaction(ONLY_SET);
    writer.segment("GE", "1", Integer.toString(envelope.controlNumber()));
    writer.endInterchange(envelope, 1);
  }
}
