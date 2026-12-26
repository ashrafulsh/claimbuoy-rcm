package io.claimbuoy.billing.domain.scrub;

import io.claimbuoy.billing.domain.Encounter.Fault;
import io.claimbuoy.billing.domain.scrub.Condition.BuiltIn;
import io.claimbuoy.billing.domain.scrub.Condition.Operator;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public final class ConditionReader {

  public record Read(Condition condition, List<Fault> faults) {}

  private static final class Wrong extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient Fault fault;

    Wrong(String at, String detail) {
      super(detail, null, false, false);
      this.fault = new Fault(at, detail);
    }
  }

  private static final int MOST_DEPTH = 8;
  private static final int MOST_PARTS = 100;
  private static final int MOST_VALUES = 100;
  private static final int LONGEST_VALUE = 60;
  private static final Set<String> LOOPS = Set.of("forAny", "forEach");

  private int parts;

  private ConditionReader() {}

  public static Read read(Object tree, String at) {
    ConditionReader reader = new ConditionReader();
    try {
      Condition condition = reader.node(tree, at, 1, EnumSet.of(Field.In.CLAIM));
      if (reader.parts > MOST_PARTS) {
        throw new Wrong(at, "A condition has at most 100 parts.");
      }
      return new Read(condition, List.of());
    } catch (Wrong wrong) {
      return new Read(null, List.of(wrong.fault));
    }
  }

  private Condition node(Object tree, String at, int depth, Set<Field.In> seen) {
    if (depth > MOST_DEPTH) {
      throw new Wrong(at, "A condition is at most 8 levels deep.");
    }
    parts++;
    if (!(tree instanceof Map<?, ?> map)) {
      throw new Wrong(at, "Write a condition such as {\"eq\":[\"payer.id\",\"ZZPAY01\"]}.");
    }
    if (map.size() == 2 && map.containsKey("where")) {
      return loop(map, at, depth, seen);
    }
    if (map.size() != 1) {
      throw new Wrong(at, "Write one check here. Join more of them with \"all\" or \"any\".");
    }
    Map.Entry<?, ?> only = map.entrySet().iterator().next();
    String name = String.valueOf(only.getKey());
    String inner = at + "/" + name;
    return switch (name) {
      case "all" -> new Condition.All(list(only.getValue(), inner, depth, seen));
      case "any" -> new Condition.AnyOf(list(only.getValue(), inner, depth, seen));
      case "not" -> new Condition.Not(node(only.getValue(), inner, depth + 1, seen));
      case "exists" -> new Condition.Present(true, field(only.getValue(), inner, seen));
      case "missing" -> new Condition.Present(false, field(only.getValue(), inner, seen));
      case "count" -> count(only.getValue(), inner, seen);
      default -> other(name, only.getValue(), at, seen);
    };
  }

  private List<Condition> list(Object value, String at, int depth, Set<Field.In> seen) {
    if (!(value instanceof List<?> all) || all.isEmpty()) {
      throw new Wrong(at, "Write a list of at least one condition.");
    }
    List<Condition> found = new ArrayList<>();
    for (int place = 0; place < all.size(); place++) {
      found.add(node(all.get(place), at + "/" + place, depth + 1, seen));
    }
    return found;
  }

  private Condition loop(Map<?, ?> map, String at, int depth, Set<Field.In> seen) {
    String name =
        LOOPS.stream()
            .filter(map::containsKey)
            .findFirst()
            .orElseThrow(() -> new Wrong(at, "Write \"forAny\" or \"forEach\" beside \"where\"."));
    String inner = at + "/" + name;
    boolean isEach = "forEach".equals(name);
    if (isEach && depth > 1) {
      throw new Wrong(inner, "\"forEach\" stands only at the outside. Use \"forAny\" here.");
    }
    Field.In over = listNamed(map.get(name));
    if (over == null) {
      throw new Wrong(inner, "Write \"lines\" or \"diagnoses\".");
    }
    if (seen.contains(over)) {
      throw new Wrong(inner, "This condition looks at each of them already.");
    }
    Set<Field.In> now = EnumSet.copyOf(seen);
    now.add(over);
    return new Condition.Loop(isEach, over, node(map.get("where"), at + "/where", depth + 1, now));
  }

  private static Field.In listNamed(Object value) {
    return "lines".equals(value)
        ? Field.In.LINES
        : "diagnoses".equals(value) ? Field.In.DIAGNOSES : null;
  }

  private Condition other(String name, Object value, String at, Set<Field.In> seen) {
    for (BuiltIn fact : BuiltIn.values()) {
      if (fact.text().equals(name)) {
        if (!"line".equals(value) || !seen.contains(Field.In.LINES)) {
          throw new Wrong(at + "/" + name, "Write \"line\", inside a check of the lines.");
        }
        return new Condition.Prepared(fact);
      }
    }
    Operator operator =
        operator(name, one -> true)
            .orElseThrow(() -> new Wrong(at, "\"" + shortened(name) + "\" is not a known check."));
    return compare(operator, value, at + "/" + name, seen);
  }

  private static Optional<Operator> operator(Object name, Predicate<Operator> wanted) {
    return Arrays.stream(Operator.values())
        .filter(one -> one.text().equals(name))
        .filter(wanted)
        .findFirst();
  }

  private static Condition compare(Operator operator, Object value, String at, Set<Field.In> seen) {
    if (!(value instanceof List<?> pair) || pair.size() != 2) {
      throw new Wrong(at, "Write a field and a value.");
    }
    Field field = field(pair.getFirst(), at + "/0", seen);
    if (operator.isOrder() && !field.type().isOrdered()
        || operator == Operator.MATCHES && !field.type().isText()) {
      throw new Wrong(at, "This check does not fit " + field.text() + ".");
    }
    String place = at + "/1";
    Object wanted = pair.getLast();
    if (operator != Operator.IN && operator != Operator.NOT_IN) {
      return new Condition.Compare(
          operator, field, List.of(value(field, wanted, place, operator == Operator.MATCHES)));
    }
    if (!(wanted instanceof List<?> all) || all.isEmpty() || all.size() > MOST_VALUES) {
      throw new Wrong(place, "Write a list of 1 to 100 values.");
    }
    return new Condition.Compare(
        operator, field, all.stream().map(one -> value(field, one, place, false)).toList());
  }

  private static Condition count(Object value, String at, Set<Field.In> seen) {
    if (!(value instanceof List<?> all) || all.size() != 3) {
      throw new Wrong(at, "Write what to count, a check and a number.");
    }
    Field.In list = listNamed(all.getFirst());
    Field field = list == null ? field(all.getFirst(), at + "/0", seen) : null;
    if (field != null && !field.type().isList()) {
      throw new Wrong(at + "/0", "Count \"lines\", \"diagnoses\" or a field that holds a list.");
    }
    Operator operator =
        operator(all.get(1), one -> one.isOrder() || one == Operator.EQ || one == Operator.NE)
            .orElseThrow(() -> new Wrong(at + "/1", "Write one of eq, ne, gt, gte, lt and lte."));
    return new Condition.Count(list, field, operator, number(all.getLast(), at + "/2"));
  }

  private static Field field(Object name, String at, Set<Field.In> seen) {
    return Field.of(String.valueOf(name))
        .filter(field -> seen.contains(field.where()))
        .orElseThrow(
            () ->
                new Wrong(
                    at,
                    "Use one of these fields: "
                        + Arrays.stream(Field.values())
                            .filter(field -> seen.contains(field.where()))
                            .map(Field::text)
                            .collect(Collectors.joining(", "))
                        + "."));
  }

  private static Object value(Field field, Object value, String at, boolean isMask) {
    return switch (field.type()) {
      case NUMBER, MONEY, NUMBERS -> number(value, at);
      case FLAG -> {
        if (!(value instanceof Boolean)) {
          throw new Wrong(at, "Write true or false.");
        }
        yield value;
      }
      case DATE -> day(value, at);
      case TEXT, TEXTS -> {
        if (!(value instanceof String text) || text.isBlank() || text.length() > LONGEST_VALUE) {
          throw new Wrong(at, "Write a text of 1 to 60 signs.");
        }
        if (!isMask && !field.choices().isEmpty() && !field.choices().contains(text)) {
          throw new Wrong(at, "Write one of " + String.join(", ", field.choices()) + ".");
        }
        yield text;
      }
    };
  }

  private static long number(Object value, String at) {
    if (value instanceof Integer || value instanceof Long) {
      return ((Number) value).longValue();
    }
    throw new Wrong(at, "Write a whole number.");
  }

  private static LocalDate day(Object value, String at) {
    try {
      return LocalDate.parse(String.valueOf(value));
    } catch (DateTimeParseException wrong) {
      throw new Wrong(at, "Write a day such as 2027-01-31.");
    }
  }

  private static String shortened(String text) {
    return text.length() > LONGEST_VALUE ? text.substring(0, LONGEST_VALUE) : text;
  }
}
