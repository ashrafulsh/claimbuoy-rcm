package io.claimbuoy.billing.domain.scrub;

import io.claimbuoy.billing.domain.AuthNeed;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public sealed interface Condition {

  enum Operator {
    EQ("eq"),
    NE("ne"),
    IN("in"),
    NOT_IN("notIn"),
    GT("gt"),
    GTE("gte"),
    LT("lt"),
    LTE("lte"),
    MATCHES("matches");

    private final String text;

    Operator(String text) {
      this.text = text;
    }

    String text() {
      return text;
    }

    boolean isOrder() {
      return this == GT || this == GTE || this == LT || this == LTE;
    }

    private IntPredicate order() {
      return switch (this) {
        case EQ -> result -> result == 0;
        case NE -> result -> result != 0;
        case GT -> result -> result > 0;
        case GTE -> result -> result >= 0;
        case LT -> result -> result < 0;
        case LTE -> result -> result <= 0;
        case IN, NOT_IN, MATCHES -> throw new IllegalStateException(text);
      };
    }
  }

  enum BuiltIn {
    PAIR_CONFLICT("pairConflict", Set.of(Field.LINE_PAIR_WITH)),
    UNITS_OVER("unitsOver", Set.of(Field.LINE_UNITS, Field.LINE_UNIT_LIMIT)),
    AUTH_NEEDED("authNeeded", Set.of(Field.LINE_AUTH)),
    DUPLICATE("duplicateOfEncounter", Set.of(Field.LINE_DUPLICATE));

    private final String text;
    private final Set<Field> fields;

    BuiltIn(String text, Set<Field> fields) {
      this.text = text;
      this.fields = fields;
    }

    String text() {
      return text;
    }
  }

  boolean holds(Seen scope);

  Stream<Field> read();

  Map<String, Object> tree();

  default Set<Field> fields() {
    return read().collect(Collectors.toSet());
  }

  record All(List<Condition> parts) implements Condition {
    public All {
      parts = List.copyOf(parts);
    }

    @Override
    public boolean holds(Seen scope) {
      return parts.stream().allMatch(part -> part.holds(scope));
    }

    @Override
    public Stream<Field> read() {
      return parts.stream().flatMap(Condition::read);
    }

    @Override
    public Map<String, Object> tree() {
      return Map.of("all", parts.stream().map(Condition::tree).toList());
    }
  }

  record AnyOf(List<Condition> parts) implements Condition {
    public AnyOf {
      parts = List.copyOf(parts);
    }

    @Override
    public boolean holds(Seen scope) {
      return parts.stream().anyMatch(part -> part.holds(scope));
    }

    @Override
    public Stream<Field> read() {
      return parts.stream().flatMap(Condition::read);
    }

    @Override
    public Map<String, Object> tree() {
      return Map.of("any", parts.stream().map(Condition::tree).toList());
    }
  }

  record Not(Condition part) implements Condition {
    @Override
    public boolean holds(Seen scope) {
      return !part.holds(scope);
    }

    @Override
    public Stream<Field> read() {
      return part.read();
    }

    @Override
    public Map<String, Object> tree() {
      return Map.of("not", part.tree());
    }
  }

  record Loop(boolean isEach, Field.In over, Condition where) implements Condition {
    @Override
    public boolean holds(Seen scope) {
      return matching(scope).findAny().isPresent();
    }

    Stream<Seen> matching(Seen scope) {
      Stream<Seen> all =
          over == Field.In.LINES
              ? scope.subject().lines().stream().map(scope::with)
              : scope.subject().diagnoses().stream().map(scope::with);
      return all.filter(where::holds);
    }

    @Override
    public Stream<Field> read() {
      return where.read();
    }

    @Override
    public Map<String, Object> tree() {
      Map<String, Object> tree = new LinkedHashMap<>();
      tree.put(isEach ? "forEach" : "forAny", listOf(over));
      tree.put("where", where.tree());
      return tree;
    }
  }

  record Compare(Operator operator, Field field, List<Object> values) implements Condition {
    public Compare {
      values = List.copyOf(values);
    }

    @Override
    public boolean holds(Seen scope) {
      return switch (field.read(scope)) {
        case null -> false;
        case List<?> list -> isOfList(list);
        case Object one -> isTrue(operator, one);
      };
    }

    private boolean isOfList(List<?> list) {
      return switch (operator) {
        case NE -> list.stream().noneMatch(one -> isTrue(Operator.EQ, one));
        case NOT_IN -> list.stream().noneMatch(one -> isTrue(Operator.IN, one));
        default -> list.stream().anyMatch(one -> isTrue(operator, one));
      };
    }

    private boolean isTrue(Operator wanted, Object value) {
      return switch (wanted) {
        case IN -> values.contains(value);
        case NOT_IN -> !values.contains(value);
        case EQ -> values.getFirst().equals(value);
        case NE -> !values.getFirst().equals(value);
        case MATCHES -> Mask.covers((String) values.getFirst(), (String) value);
        case GT, GTE, LT, LTE -> wanted.order().test(compare(value, values.getFirst()));
      };
    }

    private static int compare(Object value, Object limit) {
      return value instanceof LocalDate day
          ? day.compareTo((LocalDate) limit)
          : Long.compare((Long) value, (Long) limit);
    }

    @Override
    public Stream<Field> read() {
      return Stream.of(field);
    }

    @Override
    public Map<String, Object> tree() {
      List<Object> written = values.stream().map(Compare::written).toList();
      boolean isList = operator == Operator.IN || operator == Operator.NOT_IN;
      return Map.of(operator.text(), List.of(field.text(), isList ? written : written.getFirst()));
    }

    private static Object written(Object value) {
      return value instanceof LocalDate day ? day.toString() : value;
    }
  }

  record Present(boolean isWanted, Field field) implements Condition {
    @Override
    public boolean holds(Seen scope) {
      return (field.read(scope) != null) == isWanted;
    }

    @Override
    public Stream<Field> read() {
      return Stream.of(field);
    }

    @Override
    public Map<String, Object> tree() {
      return Map.of(isWanted ? "exists" : "missing", field.text());
    }
  }

  record Count(Field.In list, Field field, Operator operator, long limit) implements Condition {
    @Override
    public boolean holds(Seen scope) {
      return operator.order().test(Long.compare(size(scope), limit));
    }

    private long size(Seen scope) {
      if (field != null) {
        return field.read(scope) instanceof List<?> all ? all.size() : 0;
      }
      return list == Field.In.LINES
          ? scope.subject().lines().size()
          : scope.subject().diagnoses().size();
    }

    @Override
    public Stream<Field> read() {
      return Stream.ofNullable(field);
    }

    @Override
    public Map<String, Object> tree() {
      return Map.of(
          "count", List.of(field == null ? listOf(list) : field.text(), operator.text(), limit));
    }
  }

  record Prepared(BuiltIn fact) implements Condition {
    @Override
    public boolean holds(Seen scope) {
      ScrubSubject.Line line = scope.line();
      return switch (fact) {
        case PAIR_CONFLICT -> line.pairWith() != null;
        case UNITS_OVER -> line.isOverUnits();
        case AUTH_NEEDED -> line.auth() != AuthNeed.Result.NOT_NEEDED;
        case DUPLICATE -> line.isDuplicate();
      };
    }

    @Override
    public Stream<Field> read() {
      return fact.fields.stream();
    }

    @Override
    public Map<String, Object> tree() {
      return Map.of(fact.text(), "line");
    }
  }

  static String listOf(Field.In where) {
    return where == Field.In.LINES ? "lines" : "diagnoses";
  }
}
