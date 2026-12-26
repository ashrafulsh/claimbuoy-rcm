package io.claimbuoy.billing.domain.scrub;

import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.CoveredBy;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

public enum Field {
  PAYER_ID("payer.id", In.CLAIM, Type.TEXT, payer(CoveredBy::id)),
  PAYER_KIND(
      "payer.kind",
      In.CLAIM,
      Type.TEXT,
      payer(one -> one.kind().name()),
      names(Payer.Kind.values())),
  PRACTICE_CODE("practice.code", In.CLAIM, Type.TEXT, scope -> scope.subject().practice()),
  PROVIDER_NPI("provider.npi", In.CLAIM, Type.TEXT, scope -> scope.subject().providerNpi()),
  PROVIDER_TAXONOMY("provider.taxonomy", In.CLAIM, Type.TEXT, scope -> scope.subject().taxonomy()),
  PATIENT_AGE("patient.age", In.CLAIM, Type.NUMBER, scope -> scope.subject().patient().age()),
  PATIENT_HAS_BIRTH_DATE(
      "patient.hasBirthDate",
      In.CLAIM,
      Type.FLAG,
      scope -> scope.subject().patient().hasBirthDate()),
  PATIENT_HAS_ADDRESS(
      "patient.hasAddress", In.CLAIM, Type.FLAG, scope -> scope.subject().patient().hasAddress()),
  COVERAGE_ORDER("coverage.order", In.CLAIM, Type.NUMBER, payer(CoveredBy::order)),
  COVERAGE_RELATIONSHIP(
      "coverage.relationship",
      In.CLAIM,
      Type.TEXT,
      payer(one -> one.relationship().name()),
      names(Coverage.Relationship.values())),
  COVERAGE_ELIGIBILITY_DAYS(
      "coverage.eligibilityDays", In.CLAIM, Type.NUMBER, payer(CoveredBy::eligibilityDays)),
  ENCOUNTER_DATE("encounter.date", In.CLAIM, Type.DATE, scope -> scope.subject().day()),
  ENCOUNTER_PLACE("encounter.place", In.CLAIM, Type.TEXT, scope -> scope.subject().place()),
  ENCOUNTER_DAYS_SINCE(
      "encounter.daysSince", In.CLAIM, Type.NUMBER, scope -> scope.subject().times().daysSince()),
  CLAIM_FREQUENCY("claim.frequency", In.CLAIM, Type.TEXT, scope -> scope.subject().frequency()),
  CLAIM_FILING_ENDS(
      "claim.filingEnds", In.CLAIM, Type.DATE, scope -> scope.subject().times().filingEnds()),
  CLAIM_FILING_DAYS_LEFT(
      "claim.filingDaysLeft",
      In.CLAIM,
      Type.NUMBER,
      scope -> scope.subject().times().filingDaysLeft()),
  DIAGNOSIS_NO("diagnosis.no", In.DIAGNOSES, Type.NUMBER, scope -> scope.diagnosis().no()),
  DIAGNOSIS_CODE("diagnosis.code", In.DIAGNOSES, Type.TEXT, scope -> scope.diagnosis().code()),
  DIAGNOSIS_VALID("diagnosis.valid", In.DIAGNOSES, Type.FLAG, scope -> scope.diagnosis().isValid()),
  LINE_NO("line.no", In.LINES, Type.NUMBER, scope -> scope.line().no()),
  LINE_CODE("line.code", In.LINES, Type.TEXT, scope -> scope.line().code()),
  LINE_VALID("line.valid", In.LINES, Type.FLAG, scope -> scope.line().isValid()),
  LINE_MODIFIERS("line.modifiers", In.LINES, Type.TEXTS, scope -> scope.line().modifiers()),
  LINE_UNITS("line.units", In.LINES, Type.NUMBER, scope -> scope.line().units()),
  LINE_CHARGE("line.charge", In.LINES, Type.MONEY, scope -> scope.line().chargeCents()),
  LINE_POINTERS("line.pointers", In.LINES, Type.NUMBERS, scope -> scope.line().pointers()),
  LINE_AUTH(
      "line.auth",
      In.LINES,
      Type.TEXT,
      scope -> scope.line().auth().name(),
      names(AuthNeed.Result.values())),
  LINE_AUTH_LEFT("line.authLeft", In.LINES, Type.NUMBER, scope -> scope.line().authLeft()),
  LINE_UNIT_LIMIT("line.unitLimit", In.LINES, Type.NUMBER, scope -> scope.line().unitLimit()),
  LINE_UNITS_OVER("line.unitsOver", In.LINES, Type.FLAG, scope -> scope.line().isOverUnits()),
  LINE_PAIR_WITH("line.pairWith", In.LINES, Type.TEXT, scope -> scope.line().pairWith()),
  LINE_MODIFIER_ENOUGH(
      "line.modifierEnough", In.LINES, Type.FLAG, scope -> scope.line().isModifierEnough()),
  LINE_DUPLICATE("line.duplicate", In.LINES, Type.FLAG, scope -> scope.line().isDuplicate());

  public enum In {
    CLAIM,
    LINES,
    DIAGNOSES
  }

  public enum Type {
    TEXT,
    NUMBER,
    MONEY,
    FLAG,
    DATE,
    TEXTS,
    NUMBERS;

    boolean isOrdered() {
      return this == NUMBER || this == MONEY || this == DATE || this == NUMBERS;
    }

    boolean isText() {
      return this == TEXT || this == TEXTS;
    }

    boolean isList() {
      return this == TEXTS || this == NUMBERS;
    }
  }

  private final String text;
  private final In where;
  private final Type type;
  private final Function<Seen, Object> reader;
  private final List<String> choices;

  Field(String text, In where, Type type, Function<Seen, Object> reader) {
    this(text, where, type, reader, List.of());
  }

  Field(String text, In where, Type type, Function<Seen, Object> reader, List<String> choices) {
    this.text = text;
    this.where = where;
    this.type = type;
    this.reader = reader;
    this.choices = choices;
  }

  public String text() {
    return text;
  }

  public In where() {
    return where;
  }

  public Type type() {
    return type;
  }

  public List<String> choices() {
    return choices;
  }

  public boolean isPassing() {
    return this == PATIENT_AGE || this == ENCOUNTER_DAYS_SINCE || this == CLAIM_FILING_DAYS_LEFT;
  }

  Object read(Seen scope) {
    return switch (reader.apply(scope)) {
      case null -> null;
      case Integer number -> number.longValue();
      case List<?> list when list.isEmpty() -> null;
      case List<?> list ->
          list.stream()
              .map(one -> one instanceof Integer number ? (Object) number.longValue() : one)
              .toList();
      case Object other -> other;
    };
  }

  static Optional<Field> of(String text) {
    return Arrays.stream(values()).filter(one -> one.text.equals(text)).findFirst();
  }

  private static Function<Seen, Object> payer(Function<CoveredBy, Object> reader) {
    return scope -> scope.subject().payer() == null ? null : reader.apply(scope.subject().payer());
  }

  private static List<String> names(Enum<?>[] values) {
    return Arrays.stream(values).map(Enum::name).toList();
  }
}
