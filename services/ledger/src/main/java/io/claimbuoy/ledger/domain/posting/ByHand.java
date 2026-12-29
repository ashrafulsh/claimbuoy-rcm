package io.claimbuoy.ledger.domain.posting;

import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Booked;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import io.claimbuoy.ledger.domain.posting.Role.Part;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;

public final class ByHand {

  public record Typed(
      UUID line, long paidCents, long contractCents, long governmentCents, long patientCents) {

    private static final Typed NOTHING = new Typed(null, 0, 0, 0, 0);

    static Typed of(Decided figure) {
      return new Typed(
          figure.line().id(),
          figure.paidCents(),
          figure.contractCents(),
          figure.governmentCents(),
          figure.patientCents());
    }

    private long closedCents() {
      return paidCents + givenUpCents();
    }

    private long givenUpCents() {
      return contractCents + governmentCents + patientCents;
    }

    private long givenUpAbove(Typed measure, boolean isEitherSign) {
      return LongStream.of(
              contractCents - measure.contractCents,
              governmentCents - measure.governmentCents,
              patientCents - measure.patientCents)
          .map(cents -> isEitherSign ? Math.abs(cents) : Math.max(cents, 0))
          .sum();
    }

    private boolean isEmpty() {
      return paidCents == 0 && contractCents == 0 && governmentCents == 0 && patientCents == 0;
    }
  }

  public enum Wrong {
    NO_SUCH_LINE,
    LINE_TWICE,
    OTHER_SIGN,
    MORE_THAN_OPEN,
    MORE_THAN_CHARGED,
    PAID_DIFFERS
  }

  public record Fault(int at, String part, Wrong wrong) {}

  public sealed interface Checked {}

  public record Taken(Booked booked) implements Checked {}

  public record Refused(List<Fault> faults) implements Checked {
    public Refused {
      faults = List.copyOf(faults);
    }
  }

  public record SecondPersonNeeded(long cents, Booked booked) implements Checked {}

  private static final String LINE = "claimLineId";
  private static final String PAID = "paidCents";

  private ByHand() {}

  public static List<Typed> figures(PaidClaim paid, OurClaim ours, RoleMap roles) {
    return PostingPolicy.figures(paid, ours, roles).stream().map(Typed::of).toList();
  }

  public static Checked check(
      PaidClaim paid, OurClaim ours, RoleMap roles, List<Typed> typed, UUID remittance) {
    Map<UUID, OurLine> lines =
        ours.lines().stream().collect(Collectors.toMap(OurLine::id, Function.identity()));
    List<Fault> faults = faults(paid, lines, typed);
    if (!faults.isEmpty()) {
      return new Refused(faults);
    }
    Map<UUID, Decided> figures =
        PostingPolicy.figures(paid, ours, roles).stream()
            .collect(Collectors.toMap(one -> one.line().id(), Function.identity()));
    List<Typed> touched =
        typed.stream().filter(one -> !one.isEmpty() || figures.containsKey(one.line())).toList();
    Booked booked =
        PostingPolicy.book(
            (touched.isEmpty() ? typed : touched)
                .stream()
                    .map(one -> decided(one, lines.get(one.line()), figures.get(one.line())))
                    .toList(),
            ours,
            Account.UNAPPLIED_INSURANCE,
            remittance);
    long above = givenUpAbove(paid, ours.payer(), roles, typed, figures);
    return above == 0 ? new Taken(booked) : new SecondPersonNeeded(above, booked);
  }

  private static List<Fault> faults(PaidClaim paid, Map<UUID, OurLine> lines, List<Typed> typed) {
    List<Fault> faults = new ArrayList<>();
    int sign = paid.isReversal() || paid.paidCents() < 0 ? -1 : 1;
    Set<UUID> seen = new HashSet<>();
    for (int at = 0; at < typed.size(); at++) {
      Typed one = typed.get(at);
      OurLine line = lines.get(one.line());
      if (line == null) {
        faults.add(new Fault(at, LINE, Wrong.NO_SUCH_LINE));
      } else if (!seen.add(one.line())) {
        faults.add(new Fault(at, LINE, Wrong.LINE_TWICE));
      } else {
        faults.addAll(faults(at, one, line, sign));
      }
    }
    if (faults.isEmpty() && typed.stream().mapToLong(Typed::paidCents).sum() != paid.paidCents()) {
      faults.add(new Fault(0, PAID, Wrong.PAID_DIFFERS));
    }
    return faults;
  }

  private static List<Fault> faults(int at, Typed one, OurLine line, int sign) {
    List<Fault> signs =
        Stream.<Map.Entry<String, Long>>of(
                Map.entry(PAID, one.paidCents()),
                Map.entry("contractCents", one.contractCents()),
                Map.entry("governmentCents", one.governmentCents()),
                Map.entry("patientCents", one.patientCents()))
            .filter(part -> Long.signum(part.getValue()) == -sign)
            .map(part -> new Fault(at, part.getKey(), Wrong.OTHER_SIGN))
            .toList();
    if (!signs.isEmpty()) {
      return signs;
    }
    long left = line.openCents() - one.closedCents();
    if (one.closedCents() > 0 && left < 0) {
      return List.of(new Fault(at, PAID, Wrong.MORE_THAN_OPEN));
    }
    if (one.closedCents() < 0 && left > line.chargeCents()) {
      return List.of(new Fault(at, PAID, Wrong.MORE_THAN_CHARGED));
    }
    return List.of();
  }

  private static long givenUpAbove(
      PaidClaim paid, UUID payer, RoleMap roles, List<Typed> typed, Map<UUID, Decided> figures) {
    if (paid.paidCents() == 0) {
      return typed.stream().mapToLong(one -> one.givenUpAbove(Typed.NOTHING, true)).sum();
    }
    if (!figures.isEmpty()) {
      return typed.stream()
          .mapToLong(
              one -> {
                Decided figure = figures.get(one.line());
                return one.givenUpAbove(figure == null ? Typed.NOTHING : Typed.of(figure), false);
              })
          .sum();
    }
    return whole(typed).givenUpAbove(whole(paid, payer, roles), false);
  }

  private static Typed whole(List<Typed> typed) {
    return new Typed(
        null,
        sum(typed, Typed::paidCents),
        sum(typed, Typed::contractCents),
        sum(typed, Typed::governmentCents),
        sum(typed, Typed::patientCents));
  }

  private static long sum(List<Typed> typed, ToLongFunction<Typed> part) {
    return typed.stream().mapToLong(part).sum();
  }

  private static Typed whole(PaidClaim paid, UUID payer, RoleMap roles) {
    Map<Part, Long> parts = new HashMap<>();
    try {
      for (Adjustment one : paid.all().toList()) {
        parts.merge(
            roles.of(payer, one.group(), one.reason()).part(), one.amountCents(), Math::addExact);
      }
    } catch (ArithmeticException tooLarge) {
      return Typed.NOTHING;
    }
    return new Typed(
        null,
        paid.paidCents(),
        parts.getOrDefault(Part.CONTRACT, 0L),
        parts.getOrDefault(Part.GOVERNMENT, 0L),
        parts.getOrDefault(Part.PATIENT, 0L));
  }

  private static Decided decided(Typed one, OurLine line, Decided figure) {
    return new Decided(
        line,
        one.paidCents(),
        one.contractCents(),
        one.governmentCents(),
        one.patientCents(),
        figure == null ? 0 : figure.deniedCents(),
        figure == null ? List.of() : figure.deniedCodes(),
        figure == null ? List.of() : figure.adjustments());
  }
}
