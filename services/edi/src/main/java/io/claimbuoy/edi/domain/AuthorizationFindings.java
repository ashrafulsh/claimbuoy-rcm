package io.claimbuoy.edi.domain;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public record AuthorizationFindings(
    State state,
    Trouble trouble,
    String number,
    String reasonCode,
    List<String> texts,
    List<Line> lines,
    Period whole) {

  public enum State {
    APPROVED,
    PARTIAL,
    DENIED,
    PENDED,
    FAILED
  }

  public enum Trouble {
    NO_PARTNER,
    NOT_WRITABLE,
    REFUSED,
    UNCLEAR,
    NO_NUMBER,
    TWO_NUMBERS
  }

  public record Line(String code, Integer units, LocalDate first, LocalDate last) {
    boolean isRight() {
      return CODE.matcher(code).matches()
          && (units == null || units >= 0 && units <= MOST_UNITS)
          && (first == null && last == null
              || first != null && last != null && new Period(first, last).isRight());
    }
  }

  public record Period(LocalDate first, LocalDate last) {
    public static Period of(LocalDate first, LocalDate last) {
      return first == null && last == null ? null : new Period(first, last);
    }

    boolean isRight() {
      return Stream.of(Optional.ofNullable(first), Optional.ofNullable(last))
              .flatMap(Optional::stream)
              .allMatch(day -> day.getYear() >= FIRST_YEAR && day.getYear() <= LAST_YEAR)
          && (first == null || last == null || !last.isBefore(first));
    }
  }

  public record Service(Line line, String action) {}

  public record Said(
      String action,
      List<String> numbers,
      List<String> reasons,
      List<Service> services,
      List<String> refusals,
      List<String> texts,
      Period whole) {
    public Said {
      numbers = List.copyOf(numbers);
      reasons = List.copyOf(reasons);
      services = List.copyOf(services);
      refusals = List.copyOf(refusals);
      texts = List.copyOf(texts);
    }

    public static Said nothing() {
      return new Said(null, List.of(), List.of(), List.of(), List.of(), List.of(), null);
    }

    @Override
    public String toString() {
      return "Said[" + action + "]";
    }
  }

  public static final String IN_FULL = "A1";
  public static final String PENDED = "A4";

  private static final Set<String> IN_PART = Set.of("A2", "A6");
  private static final String NOT_GIVEN = "A3";
  private static final int MOST_UNITS = 99_999;
  private static final int FIRST_YEAR = 1990;
  private static final int LAST_YEAR = 2199;
  private static final int MOST_LINES = 20;
  private static final int MOST_TEXTS = 50;
  private static final Pattern CODE = Pattern.compile("[A-Z0-9.-]{1,20}");
  private static final Pattern NUMBER = Pattern.compile("[!-~]{1,50}");
  private static final Pattern REASON = Pattern.compile("[A-Za-z0-9._-]{1,30}");

  public AuthorizationFindings {
    texts = List.copyOf(texts);
    lines = List.copyOf(lines);
  }

  public static AuthorizationFindings failed(Trouble trouble) {
    return new AuthorizationFindings(State.FAILED, trouble, null, null, List.of(), List.of(), null);
  }

  public static AuthorizationFindings of(Said said) {
    List<String> texts = said.texts().stream().limit(MOST_TEXTS).toList();
    if (!said.refusals().isEmpty()) {
      return without(State.FAILED, Trouble.REFUSED, said.refusals(), texts);
    }
    Set<String> actions =
        Stream.concat(
                Stream.ofNullable(said.action()),
                said.services().stream().map(Service::action).filter(Objects::nonNull))
            .collect(Collectors.toSet());
    if (actions.contains(PENDED)) {
      return without(State.PENDED, null, said.reasons(), texts);
    }
    boolean gives = actions.contains(IN_FULL) || actions.stream().anyMatch(IN_PART::contains);
    if (actions.equals(Set.of(NOT_GIVEN))) {
      return without(State.DENIED, null, said.reasons(), texts);
    }
    if (!gives || !isRight(said, actions)) {
      return without(State.FAILED, Trouble.UNCLEAR, said.reasons(), texts);
    }
    List<String> numbers =
        said.numbers().stream()
            .map(String::strip)
            .filter(Predicate.not(String::isEmpty))
            .distinct()
            .toList();
    if (numbers.size() != 1 || !NUMBER.matcher(numbers.getFirst()).matches()) {
      return without(
          State.FAILED,
          numbers.isEmpty()
              ? Trouble.NO_NUMBER
              : numbers.size() > 1 ? Trouble.TWO_NUMBERS : Trouble.UNCLEAR,
          said.reasons(),
          texts);
    }
    return new AuthorizationFindings(
        actions.equals(Set.of(IN_FULL)) && said.action() != null ? State.APPROVED : State.PARTIAL,
        null,
        numbers.getFirst(),
        reason(said.reasons()),
        texts,
        said.services().stream().map(AuthorizationFindings::given).toList(),
        said.whole());
  }

  private static boolean isRight(Said said, Set<String> actions) {
    Set<String> codes = new HashSet<>();
    return !NOT_GIVEN.equals(said.action())
        && (said.whole() == null || said.whole().isRight())
        && actions.stream()
            .allMatch(one -> one.equals(IN_FULL) || one.equals(NOT_GIVEN) || IN_PART.contains(one))
        && said.services().size() <= MOST_LINES
        && said.services().stream()
            .allMatch(
                one ->
                    given(one).isRight()
                        && codes.add(one.line().code())
                        && (one.line().units() != null || !isPart(said, one)));
  }

  private static boolean isPart(Said said, Service one) {
    return IN_PART.contains(Objects.requireNonNullElse(actionOf(said, one), ""));
  }

  private static String actionOf(Said said, Service one) {
    return one.action() == null ? said.action() : one.action();
  }

  private static Line given(Service one) {
    return NOT_GIVEN.equals(one.action()) || Integer.valueOf(0).equals(one.line().units())
        ? new Line(one.line().code(), 0, null, null)
        : one.line();
  }

  private static AuthorizationFindings without(
      State state, Trouble trouble, List<String> reasons, List<String> texts) {
    return new AuthorizationFindings(state, trouble, null, reason(reasons), texts, List.of(), null);
  }

  private static String reason(List<String> reasons) {
    Optional<String> first =
        reasons.stream().filter(one -> REASON.matcher(one).matches()).findFirst();
    return first.orElse(null);
  }

  @Override
  public String toString() {
    return "AuthorizationFindings[" + state + "]";
  }
}
