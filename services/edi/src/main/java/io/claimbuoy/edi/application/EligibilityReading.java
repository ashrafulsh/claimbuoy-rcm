package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.Findings;
import io.claimbuoy.edi.domain.Findings.State;
import io.claimbuoy.edi.domain.Findings.Words;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.x12.X12Event;
import io.claimbuoy.x12.X12Event.Benefit;
import io.claimbuoy.x12.X12Event.EligibilityAnswer;
import io.claimbuoy.x12.X12Event.Period;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import io.claimbuoy.x12.X12Event.TransactionStart;
import io.claimbuoy.x12.X12Reader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

record EligibilityReading(Reading reading, Optional<RawFile.Reason> trouble, Findings findings) {

  private static final String ACTIVE = "1";
  private static final String INACTIVE = "6";
  private static final String COINSURANCE = "A";
  private static final String COPAY = "B";
  private static final String DEDUCTIBLE = "C";
  private static final String LEFT = "29";
  private static final String ONE_PERSON = "IND";
  private static final String OUT_OF_NETWORK = "N";
  private static final String COVERED_DAYS = "307";
  private static final String LAST_DAY = "357";
  private static final Set<String> WHOLE = Set.of("23", "26");
  private static final Set<String> UNKNOWN_PERSON = Set.of("67", "75");
  private static final Set<String> ABOVE_THE_PERSON = Set.of("20", "21");
  private static final int MOST_BENEFITS = 200;
  private static final int MOST_TEXTS = 50;

  static EligibilityReading of(
      byte[] content,
      Partner.Details partner,
      String trace,
      String memberId,
      String serviceType,
      LocalDate day) {
    try {
      Reading reading = FileReading.of(new ByteArrayInputStream(content));
      Optional<RawFile.Reason> trouble = reading.trouble(partner, Set.of());
      List<EligibilityAnswer> answers =
          trouble.isPresent() ? List.of() : about(trace, accepted(content));
      return new EligibilityReading(
          reading, trouble, findings(answers, memberId, serviceType, day));
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
  }

  private static List<EligibilityAnswer> accepted(byte[] content) throws IOException {
    List<EligibilityAnswer> accepted = new ArrayList<>();
    List<EligibilityAnswer> ofTheSet = new ArrayList<>();
    new X12Reader()
        .read(
            new ByteArrayInputStream(content),
            (X12Event event) -> {
              switch (event) {
                case TransactionStart _ -> ofTheSet.clear();
                case EligibilityAnswer answer -> ofTheSet.add(answer);
                case TransactionEnd end -> {
                  if (end.accepted()) {
                    accepted.addAll(ofTheSet);
                  }
                }
                default -> {}
              }
            });
    return accepted;
  }

  private static List<EligibilityAnswer> about(String trace, List<EligibilityAnswer> all) {
    return all.stream()
        .filter(
            answer ->
                answer.traces().contains(trace)
                    || answer.traces().isEmpty() && ABOVE_THE_PERSON.contains(answer.level()))
        .toList();
  }

  private static Findings findings(
      List<EligibilityAnswer> answers, String memberId, String serviceType, LocalDate day) {
    List<String> refusals =
        answers.stream().flatMap(answer -> answer.refusals().stream()).distinct().toList();
    List<Benefit> all = answers.stream().flatMap(answer -> answer.benefits().stream()).toList();
    if (all.isEmpty() && refusals.isEmpty()) {
      return Findings.unclear();
    }
    List<Benefit> asked =
        all.stream()
            .filter(one -> one.procedure().isEmpty())
            .filter(one -> one.serviceTypes().isEmpty() || one.serviceTypes().contains(serviceType))
            .toList();
    List<Period> days =
        Stream.concat(
                answers.stream().flatMap(answer -> answer.periods().stream()),
                asked.stream().flatMap(one -> one.periods().stream()))
            .filter(period -> period.kind().equals(COVERED_DAYS))
            .toList();
    State state = state(refusals, asked, days, day);
    String known =
        answers.stream()
            .map(EligibilityAnswer::memberId)
            .filter(Predicate.not(String::isEmpty))
            .findFirst()
            .orElse("");
    List<Benefit> amounts = asked.stream().filter(EligibilityReading::isForThePerson).toList();
    return new Findings(
        state,
        null,
        cents(amounts, one -> one.kind().equals(COPAY)),
        only(
            amounts.stream()
                .filter(one -> one.kind().equals(COINSURANCE))
                .map(Benefit::share)
                .filter(Objects::nonNull)
                .map(BigDecimal::stripTrailingZeros)),
        cents(amounts, one -> one.kind().equals(DEDUCTIBLE) && WHOLE.contains(one.period())),
        cents(amounts, one -> one.kind().equals(DEDUCTIBLE) && one.period().equals(LEFT)),
        state == State.INACTIVE ? endBefore(days, day) : null,
        !known.isEmpty() && !known.equals(memberId),
        refusals,
        all.stream().limit(MOST_BENEFITS).map(EligibilityReading::shown).toList(),
        new Words(
            known,
            all.stream().flatMap(one -> one.messages().stream()).limit(MOST_TEXTS).toList()));
  }

  private static State state(
      List<String> refusals, List<Benefit> asked, List<Period> days, LocalDate day) {
    if (!refusals.isEmpty()) {
      return UNKNOWN_PERSON.containsAll(refusals) ? State.NOT_FOUND : State.REJECTED;
    }
    boolean active = asked.stream().anyMatch(one -> one.kind().equals(ACTIVE));
    boolean inactive = asked.stream().anyMatch(one -> one.kind().equals(INACTIVE));
    if (active == inactive) {
      return State.UNCLEAR;
    }
    if (inactive) {
      return State.INACTIVE;
    }
    Stream<Period> ofTheWord =
        asked.stream()
            .filter(one -> one.kind().equals(ACTIVE))
            .flatMap(one -> one.periods().stream());
    return Stream.concat(days.stream(), ofTheWord).allMatch(one -> includes(one, day))
        ? State.ACTIVE
        : State.UNCLEAR;
  }

  private static boolean includes(Period period, LocalDate day) {
    if (period.kind().equals(LAST_DAY)) {
      return !day.isAfter(period.to());
    }
    return !day.isBefore(period.from()) && (isOneDate(period) || !day.isAfter(period.to()));
  }

  private static boolean isOneDate(Period period) {
    return period.from().equals(period.to());
  }

  private static LocalDate endBefore(List<Period> days, LocalDate day) {
    return only(
        days.stream()
            .filter(Predicate.not(EligibilityReading::isOneDate))
            .map(Period::to)
            .filter(end -> end.isBefore(day)));
  }

  private static boolean isForThePerson(Benefit one) {
    return (one.covered().isEmpty() || one.covered().equals(ONE_PERSON))
        && !one.inNetwork().equals(OUT_OF_NETWORK);
  }

  private static Long cents(List<Benefit> amounts, Predicate<Benefit> kind) {
    Long only = only(amounts.stream().filter(kind).map(Benefit::cents).filter(Objects::nonNull));
    return only == null || only < 0 ? null : only;
  }

  private static <T> T only(Stream<T> values) {
    List<T> different = values.distinct().toList();
    return different.size() == 1 ? different.getFirst() : null;
  }

  private static Findings.Benefit shown(Benefit one) {
    return new Findings.Benefit(
        one.kind(),
        one.covered(),
        one.serviceTypes(),
        one.period(),
        one.cents(),
        one.share(),
        one.inNetwork(),
        one.procedure());
  }
}
