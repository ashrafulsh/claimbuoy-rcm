package io.claimbuoy.x12;

import io.claimbuoy.x12.Claim.Address;
import io.claimbuoy.x12.Claim.Coverage;
import io.claimbuoy.x12.Claim.Dependent;
import io.claimbuoy.x12.Claim.Frequency;
import io.claimbuoy.x12.Claim.Line;
import io.claimbuoy.x12.Claim.Person;
import io.claimbuoy.x12.Claim.Provider;
import io.claimbuoy.x12.Claim.Rendering;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

final class Samples {
  static final Envelope ENVELOPE =
      new Envelope("ZZBILLER", "ZZCLEAR", LocalDateTime.of(2026, 12, 24, 9, 30), 41, false);
  static final ClaimFile.Header HEADER =
      new ClaimFile.Header("ZZBATCH1", "ZZ BILLING CO", "ZZ DESK", "5550100", "ZZ CLEARING");
  static final Address ADDRESS = new Address("1 ZZ STREET", "", "DEMOVILLE", "ZZ", "00000");
  static final Provider PROVIDER =
      new Provider("ZZ DEMO GROUP", "9000000015", "009999999", "ZZ0000000X", ADDRESS);

  private Samples() {}

  static Claim childClaim() {
    return new Claim(
        PROVIDER,
        new Coverage("P", "ZZGRP", "CI", "ZZM1", "ZZ PAYER ONE", "ZZPAY01"),
        new Person("ZZDEMO", "PARENT", "", null, "", null),
        new Dependent(
            new Person("ZZDEMO", "CHILD", "Q", LocalDate.of(2020, 1, 1), "U", ADDRESS), "19"),
        "PCN1",
        15000,
        "11",
        Frequency.ORIGINAL,
        "",
        "ZZAUTH1",
        List.of("ZZD01", "ZZD02"),
        new Rendering("ZZDOCTOR", "DEMO", "9000000023", "ZZ0000000X"),
        List.of(
            new Line(
                "L1", LocalDate.of(2026, 12, 1), "ZZ101", List.of("Z1"), 15000, 1, List.of(1, 2))));
  }

  static Claim ownClaim() {
    return new Claim(
        PROVIDER,
        new Coverage("P", "ZZGRP", "CI", "ZZM2", "ZZ PAYER ONE", "ZZPAY01"),
        new Person("ZZDEMO", "OTHER", "", LocalDate.of(1980, 2, 29), "F", ADDRESS),
        null,
        "PCN2",
        8000,
        "11",
        Frequency.REPLACEMENT,
        "ZZICN9",
        "",
        List.of("ZZD02"),
        null,
        List.of(
            new Line("L2", LocalDate.of(2026, 12, 2), "ZZ102", List.of(), 5050, 2, List.of(1)),
            new Line("L3", LocalDate.of(2026, 12, 2), "ZZ103", List.of(), 2950, 1, List.of(1))));
  }

  static ClaimFile file(Claim... claims) {
    return new ClaimFile(ENVELOPE, 7, 1, HEADER, List.of(claims));
  }

  static Claim withPatient(Claim claim, Person person) {
    return new Claim(
        claim.provider(),
        claim.coverage(),
        claim.subscriber(),
        new Dependent(person, "19"),
        claim.patientControlNumber(),
        claim.totalCents(),
        claim.placeOfService(),
        claim.frequency(),
        claim.payerClaimNumber(),
        claim.priorAuthorization(),
        claim.diagnoses(),
        claim.rendering(),
        claim.lines());
  }

  static Claim withLines(Claim claim, long total, List<Line> lines) {
    return new Claim(
        claim.provider(),
        claim.coverage(),
        claim.subscriber(),
        claim.patient(),
        claim.patientControlNumber(),
        total,
        claim.placeOfService(),
        claim.frequency(),
        claim.payerClaimNumber(),
        claim.priorAuthorization(),
        claim.diagnoses(),
        claim.rendering(),
        lines);
  }

  static String write(ClaimFile file) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      new ClaimFileWriter().write(out, file);
    } catch (IOException e) {
      throw new AssertionError(e);
    }
    return out.toString(StandardCharsets.US_ASCII);
  }

  static List<X12Event> read(String text) {
    return read(text.getBytes(StandardCharsets.UTF_8));
  }

  static List<X12Event> read(byte[] bytes) {
    List<X12Event> events = new ArrayList<>();
    try {
      new X12Reader().read(new ByteArrayInputStream(bytes), events::add);
    } catch (IOException e) {
      throw new AssertionError(e);
    }
    return events;
  }

  static <T extends X12Event> List<T> only(List<X12Event> events, Class<T> type) {
    return events.stream().filter(type::isInstance).map(type::cast).toList();
  }

  static List<Issue.Type> issueTypes(List<X12Event> events) {
    return only(events, Issue.class).stream().map(Issue::type).toList();
  }

  static String resource(String path) {
    try (var in = Samples.class.getResourceAsStream(path)) {
      return new String(in.readAllBytes(), StandardCharsets.US_ASCII);
    } catch (IOException e) {
      throw new AssertionError(e);
    }
  }
}
