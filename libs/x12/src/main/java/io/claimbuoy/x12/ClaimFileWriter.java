package io.claimbuoy.x12;

import io.claimbuoy.x12.Claim.Address;
import io.claimbuoy.x12.Claim.Coverage;
import io.claimbuoy.x12.Claim.Line;
import io.claimbuoy.x12.Claim.Person;
import io.claimbuoy.x12.Claim.Provider;
import io.claimbuoy.x12.Claim.Rendering;
import io.claimbuoy.x12.ContentException.Code;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public final class ClaimFileWriter {
  private static final int MOST_LINES = 50;
  private static final int MOST_DIAGNOSES = 12;
  private static final int MOST_MODIFIERS = 4;
  private static final int MOST_POINTERS = 4;

  public Optional<ContentException> check(Claim claim) {
    try {
      Levels levels = new Levels(new SegmentWriter(OutputStream.nullOutputStream()));
      levels.claim(claim);
      return Optional.empty();
    } catch (ContentException e) {
      return Optional.of(e);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public void write(OutputStream out, ClaimFile file) throws IOException {
    if (file.claims().isEmpty()) {
      throw new ContentException("claims", Code.EMPTY);
    }
    send(new SegmentWriter(OutputStream.nullOutputStream()), file);
    send(new SegmentWriter(out), file);
  }

  private static void send(SegmentWriter writer, ClaimFile file) throws IOException {
    String version = SchemaPack.CLAIM.gs08();
    String setControl = SegmentWriter.control("setControl", file.setControl());
    Envelope envelope = file.envelope();
    ClaimFile.Header header = file.header();
    writer.startInterchange(envelope);
    writer.startGroup("HC", envelope, file.groupControl(), version);
    writer.startTransaction("837", setControl, version);
    writer.segment(
        "BHT",
        "0019",
        "00",
        Characters.required("header.batchReference", header.batchReference(), 1, 50),
        SegmentWriter.DATE.format(envelope.createdAt()),
        SegmentWriter.TIME.format(envelope.createdAt()),
        "CH");
    writer.segment(
        "NM1",
        "41",
        "2",
        Characters.required("header.submitterName", header.submitterName(), 1, 60),
        "",
        "",
        "",
        "",
        "46",
        Characters.required("envelope.senderId", envelope.senderId(), 2, 15));
    writer.segment(
        "PER",
        "IC",
        Characters.required("header.contactName", header.contactName(), 1, 60),
        "TE",
        Characters.required("header.contactPhone", header.contactPhone(), 1, 256));
    writer.segment(
        "NM1",
        "40",
        "2",
        Characters.required("header.receiverName", header.receiverName(), 1, 60),
        "",
        "",
        "",
        "",
        "46",
        Characters.required("envelope.receiverId", envelope.receiverId(), 2, 15));
    Levels levels = new Levels(writer);
    for (Claim claim : file.claims()) {
      levels.claim(claim);
    }
    writer.endTransaction(setControl);
    writer.segment("GE", "1", Integer.toString(file.groupControl()));
    writer.endInterchange(envelope, 1);
  }

  private static final class Levels {
    private final SegmentWriter writer;
    private Provider provider;
    private int providerLevel;
    private int level;

    Levels(SegmentWriter writer) {
      this.writer = writer;
    }

    void claim(Claim claim) throws IOException {
      if (!claim.provider().equals(provider)) {
        provider(claim.provider());
      }
      boolean dependent = claim.patient() != null;
      subscriber(claim, dependent);
      if (dependent) {
        level(level, "23", "0");
        writer.segment(
            "PAT",
            Characters.required("patient.relationship", claim.patient().relationship(), 2, 2));
        person("patient", "QC", claim.patient().person(), "", "", true);
      }
      claimBody(claim);
    }

    private void provider(Provider next) throws IOException {
      level(0, "20", "1");
      providerLevel = level;
      String taxonomy = Characters.optional("provider.taxonomy", next.taxonomy(), 1, 50);
      if (!taxonomy.isEmpty()) {
        writer.segment("PRV", "BI", "PXC", taxonomy);
      }
      writer.segment(
          "NM1",
          "85",
          "2",
          Characters.required("provider.name", next.name(), 1, 60),
          "",
          "",
          "",
          "",
          "XX",
          Characters.required("provider.npi", next.npi(), 10, 10));
      address("provider.address", next.address());
      writer.segment("REF", "EI", Characters.required("provider.taxId", next.taxId(), 1, 50));
      provider = next;
    }

    private void subscriber(Claim claim, boolean dependent) throws IOException {
      Coverage coverage = claim.coverage();
      level(providerLevel, "22", dependent ? "1" : "0");
      writer.segment(
          "SBR",
          Characters.required("coverage.order", coverage.order(), 1, 1),
          dependent ? "" : "18",
          Characters.optional("coverage.groupNumber", coverage.groupNumber(), 1, 50),
          "",
          "",
          "",
          "",
          "",
          Characters.required("coverage.filingCode", coverage.filingCode(), 1, 2));
      person(
          "subscriber",
          "IL",
          claim.subscriber(),
          "MI",
          Characters.required("coverage.memberId", coverage.memberId(), 2, 80),
          !dependent);
      writer.segment(
          "NM1",
          "PR",
          "2",
          Characters.required("coverage.payerName", coverage.payerName(), 1, 60),
          "",
          "",
          "",
          "",
          "PI",
          Characters.required("coverage.payerId", coverage.payerId(), 2, 80));
    }

    private void person(
        String field,
        String role,
        Person person,
        String qualifier,
        String identifier,
        boolean complete)
        throws IOException {
      writer.segment(
          "NM1",
          role,
          "1",
          Characters.required(field + ".lastName", person.lastName(), 1, 60),
          Characters.optional(field + ".firstName", person.firstName(), 1, 35),
          Characters.optional(field + ".middleName", person.middleName(), 1, 25),
          "",
          "",
          qualifier,
          identifier);
      if (complete || person.address() != null) {
        address(field + ".address", person.address());
      }
      if (complete || person.birthDate() != null) {
        writer.segment(
            "DMG",
            "D8",
            date(field + ".birthDate", person.birthDate()),
            Characters.required(field + ".sex", person.sex(), 1, 1));
      }
    }

    private void address(String field, Address address) throws IOException {
      if (address == null) {
        throw new ContentException(field, Code.EMPTY);
      }
      writer.segment(
          "N3",
          Characters.required(field + ".line1", address.line1(), 1, 55),
          Characters.optional(field + ".line2", address.line2(), 1, 55));
      writer.segment(
          "N4",
          Characters.required(field + ".city", address.city(), 2, 30),
          Characters.required(field + ".state", address.state(), 2, 2),
          Characters.required(field + ".zip", address.zip(), 3, 15));
    }

    private void claimBody(Claim claim) throws IOException {
      size("lines", claim.lines(), 1, MOST_LINES);
      size("diagnoses", claim.diagnoses(), 1, MOST_DIAGNOSES);
      long sum = 0;
      for (int i = 0; i < claim.lines().size(); i++) {
        long charge = claim.lines().get(i).chargeCents();
        amount("lines[" + i + "].chargeCents", charge);
        sum += charge;
      }
      if (sum != claim.totalCents()) {
        throw new ContentException("totalCents", Code.AMOUNT);
      }
      writer.segment(
          "CLM",
          Characters.required("patientControlNumber", claim.patientControlNumber(), 1, 38),
          amount("totalCents", claim.totalCents()),
          "",
          "",
          SegmentWriter.composite(
              Characters.required("placeOfService", claim.placeOfService(), 1, 2),
              "B",
              claim.frequency().code()),
          "Y",
          "A",
          "Y",
          "Y");
      reference("F8", "payerClaimNumber", claim.payerClaimNumber());
      reference("G1", "priorAuthorization", claim.priorAuthorization());
      String[] diagnoses = new String[claim.diagnoses().size()];
      for (int i = 0; i < diagnoses.length; i++) {
        String code = Characters.required("diagnoses[" + i + "]", claim.diagnoses().get(i), 1, 30);
        diagnoses[i] = SegmentWriter.composite(i == 0 ? "ABK" : "ABF", code);
      }
      writer.segment("HI", diagnoses);
      if (claim.rendering() != null) {
        rendering(claim.rendering());
      }
      for (int i = 0; i < claim.lines().size(); i++) {
        line(i + 1, claim.lines().get(i), diagnoses.length);
      }
    }

    private void reference(String qualifier, String field, String value) throws IOException {
      String text = Characters.optional(field, value, 1, 50);
      if (!text.isEmpty()) {
        writer.segment("REF", qualifier, text);
      }
    }

    private void rendering(Rendering rendering) throws IOException {
      writer.segment(
          "NM1",
          "82",
          "1",
          Characters.required("rendering.lastName", rendering.lastName(), 1, 60),
          Characters.optional("rendering.firstName", rendering.firstName(), 1, 35),
          "",
          "",
          "",
          "XX",
          Characters.required("rendering.npi", rendering.npi(), 10, 10));
      String taxonomy = Characters.optional("rendering.taxonomy", rendering.taxonomy(), 1, 50);
      if (!taxonomy.isEmpty()) {
        writer.segment("PRV", "PE", "PXC", taxonomy);
      }
    }

    private void line(int number, Line line, int diagnoses) throws IOException {
      String field = "lines[" + (number - 1) + "]";
      size(field + ".modifiers", line.modifiers(), 0, MOST_MODIFIERS);
      size(field + ".diagnosisPointers", line.diagnosisPointers(), 1, MOST_POINTERS);
      String[] service = new String[2 + line.modifiers().size()];
      service[0] = "HC";
      service[1] = Characters.required(field + ".code", line.code(), 1, 48);
      for (int i = 0; i < line.modifiers().size(); i++) {
        service[2 + i] = Characters.required(field + ".modifiers", line.modifiers().get(i), 2, 2);
      }
      String[] pointers = new String[line.diagnosisPointers().size()];
      for (int i = 0; i < pointers.length; i++) {
        int pointer = line.diagnosisPointers().get(i);
        if (pointer < 1 || pointer > diagnoses) {
          throw new ContentException(field + ".diagnosisPointers", Code.TOO_MANY);
        }
        pointers[i] = Integer.toString(pointer);
      }
      writer.segment("LX", Integer.toString(number));
      writer.segment(
          "SV1",
          SegmentWriter.composite(service),
          amount(field + ".chargeCents", line.chargeCents()),
          "UN",
          Integer.toString(SegmentWriter.number(field + ".units", line.units(), 1)),
          "",
          "",
          SegmentWriter.composite(pointers));
      writer.segment("DTP", "472", "D8", date(field + ".serviceDate", line.serviceDate()));
      reference("6R", field + ".lineId", line.lineId());
    }

    private void level(int parent, String kind, String children) throws IOException {
      level++;
      writer.segment(
          "HL",
          Integer.toString(level),
          parent == 0 ? "" : Integer.toString(parent),
          kind,
          children);
    }

    private static String amount(String field, long cents) {
      if (cents < 0 || cents >= Cents.MOST) {
        throw new ContentException(field, Code.AMOUNT);
      }
      return Cents.format(cents);
    }

    private static String date(String field, LocalDate date) {
      if (date == null) {
        throw new ContentException(field, Code.EMPTY);
      }
      return SegmentWriter.DATE.format(date);
    }

    private static void size(String field, List<?> list, int least, int most) {
      if (list.size() < least) {
        throw new ContentException(field, Code.EMPTY);
      }
      if (list.size() > most) {
        throw new ContentException(field, Code.TOO_MANY);
      }
    }
  }
}
