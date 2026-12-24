package io.claimbuoy.x12;

import io.claimbuoy.x12.Claim.Address;
import io.claimbuoy.x12.Claim.Coverage;
import io.claimbuoy.x12.Claim.Dependent;
import io.claimbuoy.x12.Claim.Frequency;
import io.claimbuoy.x12.Claim.Line;
import io.claimbuoy.x12.Claim.Person;
import io.claimbuoy.x12.Claim.Provider;
import io.claimbuoy.x12.Claim.Rendering;
import io.claimbuoy.x12.X12Event.ClaimHeader;
import io.claimbuoy.x12.X12Event.SubmittedClaim;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ClaimAssembler implements Assembler {
  private final X12Handler handler;
  private final Map<String, Segment> header = new HashMap<>();
  private boolean headerSent;
  private final Map<String, Segment> provider = new HashMap<>();
  private final Map<String, Segment> subscriber = new HashMap<>();
  private final Map<String, Segment> patient = new HashMap<>();
  private final Map<String, Segment> claim = new HashMap<>();
  private final List<Map<String, Segment>> lines = new ArrayList<>();
  private int position;

  ClaimAssembler(X12Handler handler) {
    this.handler = handler;
  }

  @Override
  public void segment(String loop, Segment segment) {
    switch (loop) {
      case "" -> header.put(segment.tag(), segment);
      case "CB-SUBMITTER", "CB-RECEIVER" -> header.put(loop + segment.tag(), segment);
      case "CB-BILLING", "CB-PROVIDER" -> {
        if (segment.tag().equals("HL")) {
          flush();
          clear(provider, subscriber, patient);
        }
        put(provider, segment);
      }
      case "CB-SUBSCRIBER", "CB-INSURED", "CB-PAYER" -> {
        if (segment.tag().equals("HL")) {
          flush();
          clear(subscriber, patient);
        }
        subscriber.put((loop.equals("CB-PAYER") ? "PR" : "") + segment.tag(), segment);
      }
      case "CB-PATIENT", "CB-PERSON" -> {
        if (segment.tag().equals("HL")) {
          flush();
          clear(patient);
        }
        put(patient, segment);
      }
      case "CB-CLAIM", "CB-RENDERING" -> {
        if (segment.tag().equals("CLM")) {
          flush();
        }
        put(claim, segment);
      }
      case "CB-LINE" -> {
        if (segment.tag().equals("LX")) {
          lines.add(new HashMap<>());
        }
        if (!lines.isEmpty()) {
          put(lines.getLast(), segment);
        }
      }
      default -> {}
    }
  }

  @Override
  public void end() {
    flush();
  }

  @SafeVarargs
  private static void clear(Map<String, Segment>... maps) {
    for (Map<String, Segment> map : maps) {
      map.clear();
    }
  }

  private static void put(Map<String, Segment> map, Segment segment) {
    boolean qualified = segment.tag().equals("REF") || segment.tag().equals("DTP");
    map.put(qualified ? segment.tag() + segment.text(1) : segment.tag(), segment);
  }

  private static Segment get(Map<String, Segment> map, String key) {
    Segment found = map.get(key);
    return found == null ? new Segment(key, 0) : found;
  }

  private void header() {
    if (headerSent) {
      return;
    }
    headerSent = true;
    handler.on(
        new ClaimHeader(
            new ClaimFile.Header(
                get(header, "BHT").text(3),
                get(header, "CB-SUBMITTERNM1").text(3),
                get(header, "CB-SUBMITTERPER").text(2),
                get(header, "CB-SUBMITTERPER").text(4),
                get(header, "CB-RECEIVERNM1").text(3))));
  }

  private void flush() {
    header();
    if (!claim.containsKey("CLM")) {
      return;
    }
    Segment body = claim.get("CLM");
    Frequency frequency;
    try {
      frequency = Frequency.of(body.text(5, 3));
    } catch (IllegalArgumentException e) {
      throw body.wrong(5);
    }
    List<String> diagnoses = new ArrayList<>();
    Segment codes = get(claim, "HI");
    for (int at = 1; at <= 12; at++) {
      if (!codes.text(at, 2).isEmpty()) {
        diagnoses.add(codes.text(at, 2));
      }
    }
    Segment rendering = get(claim, "NM1");
    Segment insured = get(subscriber, "SBR");
    Claim built =
        new Claim(
            new Provider(
                get(provider, "NM1").text(3),
                get(provider, "NM1").text(9),
                get(provider, "REFEI").text(2),
                get(provider, "PRV").text(3),
                address(provider)),
            new Coverage(
                insured.text(1),
                insured.text(3),
                insured.text(9),
                get(subscriber, "NM1").text(9),
                get(subscriber, "PRNM1").text(3),
                get(subscriber, "PRNM1").text(9)),
            person(subscriber),
            patient.isEmpty() ? null : new Dependent(person(patient), get(patient, "PAT").text(1)),
            body.text(1),
            body.cents(2),
            body.text(5),
            frequency,
            get(claim, "REFF8").text(2),
            get(claim, "REFG1").text(2),
            diagnoses,
            rendering.text(9).isEmpty()
                ? null
                : new Rendering(
                    rendering.text(3),
                    rendering.text(4),
                    rendering.text(9),
                    get(claim, "PRV").text(3)),
            lines.stream().map(ClaimAssembler::line).toList());
    claim.clear();
    lines.clear();
    position++;
    handler.on(new SubmittedClaim(position, built));
  }

  private static Address address(Map<String, Segment> party) {
    Segment street = get(party, "N3");
    Segment city = get(party, "N4");
    return party.containsKey("N3") || party.containsKey("N4")
        ? new Address(street.text(1), street.text(2), city.text(1), city.text(2), city.text(3))
        : null;
  }

  private static Person person(Map<String, Segment> party) {
    Segment name = get(party, "NM1");
    Segment detail = get(party, "DMG");
    return new Person(
        name.text(3), name.text(4), name.text(5), detail.date(2), detail.text(3), address(party));
  }

  private static Line line(Map<String, Segment> parts) {
    Segment service = get(parts, "SV1");
    List<Integer> pointers = new ArrayList<>();
    for (int at = 1; at <= 4; at++) {
      if (!service.text(7, at).isEmpty()) {
        pointers.add(service.number(7, at));
      }
    }
    return new Line(
        get(parts, "REF6R").text(2),
        get(parts, "DTP472").date(3),
        service.text(1, 2),
        service.parts(1, 3, 6),
        service.cents(2),
        service.number(4),
        pointers);
  }
}
