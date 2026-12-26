package io.claimbuoy.billing.domain.scrub;

import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Payer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Predicate;

public record ScrubSubject(
    CoveredBy payer,
    String practice,
    String providerNpi,
    String taxonomy,
    Person patient,
    LocalDate day,
    String place,
    List<Diagnosis> diagnoses,
    List<Line> lines,
    Times times,
    String frequency) {

  public record CoveredBy(
      String id,
      Payer.Kind kind,
      int order,
      Coverage.Relationship relationship,
      Integer eligibilityDays) {}

  public record Person(Integer age, boolean hasBirthDate, boolean hasAddress) {}

  public record Diagnosis(int no, String code, boolean isValid) {}

  public record Line(
      int no,
      String code,
      boolean isValid,
      List<String> modifiers,
      int units,
      long chargeCents,
      List<Integer> pointers,
      AuthNeed.Result auth,
      Integer authLeft,
      Integer unitLimit,
      boolean isOverUnits,
      String pairWith,
      boolean isModifierEnough,
      boolean isDuplicate) {

    public Line {
      modifiers = List.copyOf(modifiers);
      pointers = List.copyOf(pointers);
    }
  }

  public record Times(int daysSince, LocalDate filingEnds, Integer filingDaysLeft) {}

  public ScrubSubject {
    diagnoses = List.copyOf(diagnoses);
    lines = List.copyOf(lines);
  }

  public String hash(Encounter.State state) {
    return hash(state.name(), field -> true);
  }

  public String contentHash() {
    return hash("", field -> !field.isPassing());
  }

  private String hash(String begin, Predicate<Field> wanted) {
    StringBuilder text = new StringBuilder(begin);
    Seen whole = new Seen(this, null, null);
    write(text, Field.In.CLAIM, whole, wanted);
    diagnoses.forEach(one -> write(text, Field.In.DIAGNOSES, whole.with(one), wanted));
    lines.forEach(one -> write(text, Field.In.LINES, whole.with(one), wanted));
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(text.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  private static void write(
      StringBuilder text, Field.In where, Seen scope, Predicate<Field> wanted) {
    for (Field field : Field.values()) {
      Object value = field.where() == where && wanted.test(field) ? field.read(scope) : null;
      if (value != null) {
        text.append(field.text()).append('=').append(value).append('\n');
      }
    }
  }
}
