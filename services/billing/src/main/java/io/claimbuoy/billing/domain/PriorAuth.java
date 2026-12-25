package io.claimbuoy.billing.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public record PriorAuth(
    UUID id,
    UUID practiceId,
    UUID patientId,
    UUID coverageId,
    UUID providerId,
    Urgency urgency,
    Route route,
    State state,
    String trace,
    int round,
    Instant createdAt,
    Instant sentAt,
    Instant dueAt,
    String number,
    String reasonCode,
    Trouble trouble,
    boolean texts,
    List<Line> lines,
    int version) {

  public enum Route {
    X12_278,
    FHIR,
    MANUAL;

    public static Route of(PayerRule.PriorAuthRoute named) {
      return named == PayerRule.PriorAuthRoute.NONE ? MANUAL : valueOf(named.name());
    }
  }

  public enum Trouble {
    NO_ANSWER,
    NO_PARTNER,
    NOT_WRITABLE,
    REFUSED,
    UNCLEAR,
    NO_NUMBER,
    TWO_NUMBERS
  }

  public record Asked(String code, int units, Days days) {}

  public record Line(Asked asked, Integer approvedUnits, int usedUnits, Days valid) {}

  public enum State {
    DRAFT,
    SENT,
    PENDED,
    APPROVED,
    PARTIAL,
    DENIED,
    FAILED,
    EXPIRED,
    USED_UP,
    CANCELLED;

    public boolean canBecome(State next) {
      return switch (this) {
        case DRAFT -> next == SENT;
        case SENT -> Set.of(APPROVED, PARTIAL, DENIED, PENDED, FAILED).contains(next);
        case PENDED -> Set.of(APPROVED, PARTIAL, DENIED).contains(next);
        case APPROVED, PARTIAL -> Set.of(EXPIRED, USED_UP, CANCELLED).contains(next);
        case DENIED, FAILED, EXPIRED, USED_UP, CANCELLED -> false;
      };
    }
  }

  public enum Urgency {
    URGENT,
    STANDARD;

    public Instant due(Instant sent, Integer urgentHours, Integer standardDays) {
      if (this == URGENT) {
        return urgentHours == null ? null : sent.plus(Duration.ofHours(urgentHours));
      }
      return standardDays == null ? null : sent.plus(Duration.ofDays(standardDays));
    }
  }

  public record Granted(String code, Integer units, Days valid) {}

  public record Ends(LocalDate first, LocalDate last) {
    Days within(Days asked) {
      LocalDate from = first == null ? asked.first() : first;
      LocalDate to = last == null ? asked.last() : last;
      return Days.areInOrder(from, to) ? new Days(from, to) : null;
    }
  }

  public record Answer(
      State state,
      String number,
      String reasonCode,
      Trouble trouble,
      boolean texts,
      List<Granted> lines,
      Ends valid) {

    public Answer {
      lines = List.copyOf(lines);
    }
  }

  public PriorAuth {
    lines = List.copyOf(lines);
  }

  public Answer settled(Answer said) {
    if (said.state() == State.PENDED || said.state() == State.FAILED) {
      return said;
    }
    Map<String, Granted> given =
        said.lines().stream().collect(Collectors.toMap(Granted::code, one -> one));
    Set<String> asked = lines.stream().map(line -> line.asked().code()).collect(Collectors.toSet());
    if (!asked.containsAll(given.keySet())) {
      return unclear(said);
    }
    List<Granted> all = lines.stream().map(line -> granted(line.asked(), said, given)).toList();
    if (said.state() == State.DENIED) {
      return with(State.DENIED, said, all);
    }
    if (all.stream().allMatch(one -> one.units() == 0)
        || all.stream().anyMatch(one -> one.units() > 0 && one.valid() == null)) {
      return unclear(said);
    }
    boolean hasAllUnits =
        IntStream.range(0, all.size())
            .allMatch(at -> all.get(at).units() >= lines.get(at).asked().units());
    boolean hasAllDays =
        IntStream.range(0, all.size())
            .allMatch(at -> isWithin(lines.get(at).asked().days(), all.get(at).valid()));
    boolean isWhole = hasAllUnits && (said.state() == State.APPROVED || hasAllDays);
    return with(isWhole ? State.APPROVED : State.PARTIAL, said, all);
  }

  private static boolean isWithin(Days asked, Days given) {
    return given != null && given.contains(asked.first()) && given.contains(asked.last());
  }

  private static Answer unclear(Answer said) {
    return new Answer(
        State.FAILED, null, said.reasonCode(), Trouble.UNCLEAR, said.texts(), List.of(), null);
  }

  private static Answer with(State state, Answer said, List<Granted> lines) {
    return new Answer(
        state, said.number(), said.reasonCode(), said.trouble(), said.texts(), lines, null);
  }

  private static Granted granted(Asked asked, Answer said, Map<String, Granted> given) {
    Granted known = given.get(asked.code());
    boolean isGiven = known == null ? said.state() == State.APPROVED : said.state() != State.DENIED;
    int units = known == null || known.units() == null ? asked.units() : known.units();
    if (!isGiven || units == 0) {
      return new Granted(asked.code(), 0, null);
    }
    Days ofTheAnswer = said.valid() == null ? asked.days() : said.valid().within(asked.days());
    return new Granted(
        asked.code(), units, known == null || known.valid() == null ? ofTheAnswer : known.valid());
  }

  public boolean isLate(Instant now) {
    return (state == State.SENT || state == State.PENDED) && dueAt != null && dueAt.isBefore(now);
  }
}
