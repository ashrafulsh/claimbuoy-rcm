package io.claimbuoy.billing.domain.scrub;

import io.claimbuoy.billing.domain.Encounter.Fault;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public record ScrubRule(
    String code,
    String name,
    Severity severity,
    Scope scope,
    Condition condition,
    String message,
    String fix,
    Target target) {

  public enum Severity {
    ERROR,
    WARNING
  }

  public enum Target {
    PATIENT,
    COVERAGE,
    ELIGIBILITY,
    AUTHORIZATION,
    VISIT,
    DIAGNOSES,
    LINE
  }

  public record Scope(Set<String> payers, Set<String> practices) {
    public Scope {
      payers = Set.copyOf(payers);
      practices = Set.copyOf(practices);
    }

    boolean covers(ScrubSubject subject) {
      return (practices.isEmpty() || practices.contains(subject.practice()))
          && (payers.isEmpty() || subject.payer() != null && payers.contains(subject.payer().id()));
    }
  }

  public record Read(ScrubRule rule, List<Fault> faults) {}

  public record Wanted(
      String code,
      String name,
      Severity severity,
      List<String> payers,
      List<String> practices,
      Object condition,
      String message,
      String fix,
      Target target) {

    public Wanted {
      payers = payers == null ? List.of() : List.copyOf(payers);
      practices = practices == null ? List.of() : List.copyOf(practices);
    }

    public Read read() {
      ConditionReader.Read known = ConditionReader.read(condition, "#/condition");
      List<Fault> found = new ArrayList<>(known.faults());
      unless(
          code != null && CODE.matcher(code).matches(),
          "#/code",
          "Write a code such as AUTH-001.",
          found);
      unless(isText(name, 80), "#/name", "Write a name of 1 to 80 signs.", found);
      unless(severity != null, "#/severity", "Choose error or warning.", found);
      unless(areKeys(payers), "#/payers", "Write up to 100 different payer ids.", found);
      unless(areKeys(practices), "#/practices", "Write up to 100 different client codes.", found);
      unless(isText(message, 300), "#/message", "Write a message of 1 to 300 signs.", found);
      if (known.condition() != null && isText(message, 300)) {
        placeholders(known.condition(), found);
      }
      unless(isText(fix, 300), "#/fix", "Say in 1 to 300 signs how to repair it.", found);
      unless(target != null, "#/target", "Choose where the repair is made.", found);
      return found.isEmpty()
          ? new Read(
              new ScrubRule(
                  code,
                  name,
                  severity,
                  new Scope(new HashSet<>(payers), new HashSet<>(practices)),
                  known.condition(),
                  message,
                  fix,
                  target),
              List.of())
          : new Read(null, found);
    }

    public ScrubRule unreadable() {
      return new ScrubRule(
          code, name, Severity.ERROR, new Scope(Set.of(), Set.of()), null, message, fix, target);
    }

    private void placeholders(Condition condition, List<Fault> found) {
      Set<Field.In> bound = EnumSet.of(Field.In.CLAIM);
      if (condition instanceof Condition.Loop loop) {
        bound.add(loop.over());
      }
      boolean areKnown =
          PLACEHOLDER
              .matcher(message)
              .results()
              .allMatch(
                  one ->
                      Field.of(one.group(1))
                          .filter(field -> bound.contains(field.where()))
                          .isPresent());
      String rest = PLACEHOLDER.matcher(message).replaceAll("");
      unless(
          areKnown && rest.indexOf('{') < 0 && rest.indexOf('}') < 0,
          "#/message",
          "Between { and } stands a known field. A field of a line or a diagnosis needs"
              + " \"forAny\" or \"forEach\" at the outside of the condition.",
          found);
    }

    private static boolean isText(String text, int most) {
      return text != null && !text.isBlank() && text.length() <= most;
    }

    private static boolean areKeys(List<String> all) {
      return all.size() <= 100
          && new HashSet<>(all).size() == all.size()
          && all.stream().allMatch(one -> KEY.matcher(one).matches());
    }

    private static void unless(boolean right, String pointer, String detail, List<Fault> found) {
      if (!right) {
        found.add(new Fault(pointer, detail));
      }
    }
  }

  private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9]{1,9}-[0-9]{3}");
  private static final Pattern KEY = Pattern.compile("[A-Za-z0-9.-]{1,80}");
  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z.]{1,40})}");

  public List<ScrubFinding> findings(ScrubSubject subject) {
    try {
      if (!scope.covers(subject)) {
        return List.of();
      }
      return places(new Seen(subject, null, null)).map(this::finding).toList();
    } catch (RuntimeException failed) {
      return List.of(
          new ScrubFinding(
              code, Severity.ERROR, null, Map.of(), "Rule " + code + " could not be evaluated."));
    }
  }

  private Stream<Seen> places(Seen whole) {
    if (condition instanceof Condition.Loop loop) {
      return loop.isEach() ? loop.matching(whole) : loop.matching(whole).limit(1);
    }
    return condition.holds(whole) ? Stream.of(whole) : Stream.empty();
  }

  private ScrubFinding finding(Seen at) {
    Set<Field> wanted = EnumSet.noneOf(Field.class);
    wanted.addAll(condition.fields());
    Matcher named = PLACEHOLDER.matcher(message);
    named.results().map(one -> Field.of(one.group(1)).orElseThrow()).forEach(wanted::add);
    Map<String, Object> inputs = new LinkedHashMap<>();
    wanted.stream()
        .filter(field -> at.has(field.where()) && field.read(at) != null)
        .forEach(field -> inputs.put(field.text(), field.read(at)));
    String text =
        PLACEHOLDER
            .matcher(message)
            .replaceAll(
                one -> Matcher.quoteReplacement(shown(Field.of(one.group(1)).orElseThrow(), at)));
    return new ScrubFinding(
        code, severity, at.line() == null ? null : at.line().no(), inputs, text);
  }

  private static String shown(Field field, Seen at) {
    return switch (field.read(at)) {
      case null -> "(nothing)";
      case Collection<?> all -> all.stream().map(String::valueOf).collect(Collectors.joining(", "));
      case Long cents when field.type() == Field.Type.MONEY ->
          "$%d.%02d".formatted(cents / 100, cents % 100);
      case Object one -> one.toString();
    };
  }
}
