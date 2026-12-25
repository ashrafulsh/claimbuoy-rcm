package io.claimbuoy.x12;

import io.claimbuoy.x12.AuthorizationRequest.Performer;
import io.claimbuoy.x12.AuthorizationRequest.Service;
import io.claimbuoy.x12.ContentException.Code;
import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDate;
import java.util.Comparator;

public final class AuthorizationFileWriter {
  private static final String ONLY_SET = "0001";

  public void write(OutputStream out, Envelope envelope, AuthorizationRequest request)
      throws IOException {
    send(new SegmentWriter(OutputStream.nullOutputStream()), envelope, request);
    send(new SegmentWriter(out), envelope, request);
  }

  private static void send(SegmentWriter writer, Envelope envelope, AuthorizationRequest request)
      throws IOException {
    if (request.services().isEmpty()) {
      throw new ContentException("services", Code.EMPTY);
    }
    String version = SchemaPack.AUTHORIZATION.gs08();
    String trace = Characters.required("trace", request.trace(), 1, 50);
    String npi = Characters.required("npi", request.npi(), 10, 10);
    writer.startInterchange(envelope);
    writer.startGroup("HI", envelope, envelope.controlNumber(), version);
    writer.startTransaction("278", ONLY_SET, version);
    writer.segment(
        "BHT",
        "0007",
        "13",
        trace,
        SegmentWriter.DATE.format(envelope.createdAt()),
        SegmentWriter.TIME.format(envelope.createdAt()));
    writer.segment("HL", "1", "", "20", "1");
    writer.organisation(
        "X3",
        Characters.required("payerName", request.payerName(), 1, 60),
        "PI",
        Characters.required("payerId", request.payerId(), 2, 80));
    writer.segment("HL", "2", "1", "21", "1");
    writer.organisation(
        "1P", Characters.required("providerName", request.providerName(), 1, 60), "XX", npi);
    writer.segment("HL", "3", "2", "22", "1");
    writer.person(
        "subscriber",
        "IL",
        request.subscriber(),
        "MI",
        Characters.required("memberId", request.memberId(), 2, 80));
    int event = 4;
    if (request.patient() != null) {
      writer.segment("HL", "4", "3", "23", "1");
      writer.person("patient", "QC", request.patient(), "", "");
      event = 5;
    }
    event(writer, event, trace, npi, request);
    writer.endTransaction(ONLY_SET);
    writer.segment("GE", "1", Integer.toString(envelope.controlNumber()));
    writer.endInterchange(envelope, 1);
  }

  private static void event(
      SegmentWriter writer, int level, String trace, String npi, AuthorizationRequest request)
      throws IOException {
    writer.segment("HL", Integer.toString(level), Integer.toString(level - 1), "EV", "1");
    writer.segment("TRN", "1", trace, npi);
    writer.segment("UM", "HS", "I", "", "11:B", "", request.urgent() ? "U" : "");
    LocalDate first =
        request.services().stream().map(Service::from).min(Comparator.naturalOrder()).orElseThrow();
    LocalDate last =
        request.services().stream().map(Service::to).max(Comparator.naturalOrder()).orElseThrow();
    days(writer, "AAH", first, last);
    Performer performer = request.performer();
    writer.segment(
        "NM1",
        "SJ",
        "1",
        Characters.required("performer.lastName", performer.lastName(), 1, 60),
        Characters.optional("performer.firstName", performer.firstName(), 1, 35),
        "",
        "",
        "",
        "XX",
        Characters.required("performer.npi", performer.npi(), 10, 10));
    int number = level;
    for (Service service : request.services()) {
      number++;
      writer.segment("HL", Integer.toString(number), Integer.toString(level), "SS", "0");
      days(writer, "472", service.from(), service.to());
      writer.segment(
          "SV1",
          SegmentWriter.composite("HC", Characters.required("code", service.code(), 1, 48)),
          "",
          "UN",
          Integer.toString(SegmentWriter.number("units", service.units(), 1)));
    }
  }

  private static void days(SegmentWriter writer, String kind, LocalDate from, LocalDate to)
      throws IOException {
    String first = SegmentWriter.DATE.format(from);
    if (from.equals(to)) {
      writer.segment("DTP", kind, "D8", first);
    } else {
      writer.segment("DTP", kind, "RD8", first + "-" + SegmentWriter.DATE.format(to));
    }
  }
}
