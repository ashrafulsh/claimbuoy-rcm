package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.PostingEvents.Decision;
import io.claimbuoy.ledger.application.PostingEvents.Kind;
import io.claimbuoy.ledger.application.PostingStore.ClaimState;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.Result;
import io.claimbuoy.ledger.application.PostingStore.Waiting;
import io.claimbuoy.ledger.application.ReversalStore.Entries;
import io.claimbuoy.ledger.application.ReversalStore.Found;
import io.claimbuoy.ledger.application.ReversalStore.Later;
import io.claimbuoy.ledger.application.ReversalStore.Link;
import io.claimbuoy.ledger.application.ReversalStore.Undone;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.LineUndo;
import io.claimbuoy.ledger.domain.Move;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.ledger.domain.posting.OurClaim;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import io.claimbuoy.ledger.domain.posting.Reason;
import io.claimbuoy.ledger.domain.posting.Reversal;
import io.claimbuoy.ledger.domain.posting.Reversal.Match;
import io.claimbuoy.ledger.domain.posting.Reversal.Original;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public class Reversals {

  static final Duration CORRECTION = Duration.ofDays(14);
  private static final String REVERSAL = "REVERSAL";
  private static final String OMITTED = "REVERSAL_PR_OMITTED";

  public sealed interface Outcome {}

  public record Ended(Result result) implements Outcome {}

  public record Left(UUID posting, Reason reason, UUID claim) implements Outcome {}

  record Taken(UUID cause, int attempt, UUID booked, List<UUID> chargeLines, long order) {}

  private record Work(Waiting row, Found found, String note) {}

  private final ReversalStore store;
  private final PostingStore postings;
  private final Journal journal;
  private final PostingEvents events;
  private final MeterRegistry metrics;

  public Reversals(
      ReversalStore store,
      PostingStore postings,
      Journal journal,
      PostingEvents events,
      MeterRegistry metrics) {
    this.store = store;
    this.postings = postings;
    this.journal = journal;
    this.events = events;
    this.metrics = metrics;
  }

  void hold(Payment payment, Collection<UUID> reversals, Set<String> numbers, Set<UUID> claims) {
    Set<UUID> all = new HashSet<>(claims);
    Set<UUID> originals = new HashSet<>();
    if (!reversals.isEmpty()) {
      List<Found> found = store.originals(reversals, true);
      found.stream().map(one -> one.original().id()).forEach(originals::add);
      store.holdExceptions(originals);
      found.stream().map(Found::claim).filter(Objects::nonNull).forEach(all::add);
    }
    postings.holdClaims(payment.practice(), numbers, all);
    if (!originals.isEmpty()) {
      store.holdPostings(originals);
    }
  }

  List<Found> choices(UUID reversal) {
    return store.originals(List.of(reversal), false);
  }

  List<Outcome> take(Payment payment, List<Waiting> rows, Account cash, UUID chosen) {
    Map<UUID, List<Found>> found = found(rows, false);
    Set<UUID> taken = new HashSet<>();
    Map<UUID, Outcome> outcomes = new HashMap<>();
    List<Work> cancelled = new ArrayList<>();
    List<Work> mirrored = new ArrayList<>();
    for (Waiting row : rows) {
      List<Found> free =
          found.getOrDefault(row.id(), List.of()).stream()
              .filter(one -> !taken.contains(one.original().id()))
              .toList();
      Optional<Found> original = chosen == null ? pick(free) : named(free, chosen);
      if (original.isEmpty()) {
        count("without_original");
        outcomes.put(
            row.id(),
            new Left(
                row.id(),
                row.claim().held() ? Reason.HELD_BY_CHECK : Reason.REVERSAL_WITHOUT_ORIGINAL,
                null));
        continue;
      }
      Found one = original.get();
      if (one.original().isParked()) {
        taken.add(one.original().id());
        cancelled.add(new Work(row, one, null));
        continue;
      }
      Match match = Reversal.compare(row.claim(), one.file());
      if (match == Match.OTHER) {
        count("differs");
        outcomes.put(row.id(), new Left(row.id(), Reason.REVERSAL_DIFFERS, one.claim()));
      } else {
        taken.add(one.original().id());
        mirrored.add(new Work(row, one, match == Match.SAME ? null : OMITTED));
      }
    }
    cancel(payment, cancelled, cash, outcomes);
    if (!mirrored.isEmpty()) {
      count(payment, mirrored);
      undoMoves(payment, REVERSAL, taken(mirrored));
      Map<UUID, Entries> booked =
          store.entries(mirrored.stream().map(work -> work.found().original().id()).toList());
      Map<UUID, List<JournalLine>> lines = new HashMap<>();
      mirrored.forEach(
          work -> {
            Entries entries = booked.get(work.found().original().id());
            lines.put(
                work.row().id(),
                entries == null ? List.of() : Reversal.mirror(entries.lines(), cash, payment.id()));
          });
      book(payment, mirrored, lines, booked).forEach(one -> outcomes.put(one.result().id(), one));
    }
    return rows.stream().map(row -> outcomes.get(row.id())).toList();
  }

  Optional<Ended> byHand(Payment payment, Waiting row, Supplier<List<JournalLine>> typed) {
    List<Found> standing = standing(found(List.of(row), true).get(row.id()));
    List<Found> exact =
        standing.stream()
            .filter(one -> one.file().paidCents() == -row.claim().paidCents())
            .toList();
    Optional<Found> original =
        pick(exact).or(() -> pick(standing)).or(() -> standing.stream().findFirst());
    if (original.isEmpty()) {
      return Optional.empty();
    }
    List<Work> work = List.of(new Work(row, original.get(), null));
    undoMoves(payment, REVERSAL, taken(work));
    Map<UUID, Entries> booked = store.entries(List.of(original.get().original().id()));
    count("by_hand");
    return Optional.of(book(payment, work, Map.of(row.id(), typed.get()), booked).getFirst());
  }

  void tell(Payment payment, List<Decision> decisions) {
    if (decisions.isEmpty()) {
      return;
    }
    Set<UUID> corrected =
        store.corrected(decisions.stream().map(one -> one.claim().id()).distinct().toList());
    events.posted(
        payment,
        decisions.stream()
            .map(one -> corrected.contains(one.claim().id()) ? one.corrects() : one)
            .toList());
  }

  private Map<UUID, List<Found>> found(List<Waiting> rows, boolean isAnyAmount) {
    return store.originals(rows.stream().map(Waiting::id).toList(), isAnyAmount).stream()
        .collect(Collectors.groupingBy(Found::reversal));
  }

  private static List<Found> standing(List<Found> found) {
    return found == null
        ? List.of()
        : found.stream().filter(one -> !one.original().isParked()).toList();
  }

  private static Optional<Found> named(List<Found> found, UUID chosen) {
    return found.stream().filter(one -> one.original().id().equals(chosen)).findFirst();
  }

  private static Optional<Found> pick(List<Found> found) {
    boolean hasNewDecision = found.stream().anyMatch(Found::hasNewDecision);
    return Reversal.pick(found.stream().map(Found::original).toList(), hasNewDecision)
        .map(Original::id)
        .flatMap(id -> named(found, id));
  }

  private void cancel(
      Payment payment, List<Work> works, Account cash, Map<UUID, Outcome> outcomes) {
    if (works.isEmpty()) {
      return;
    }
    Map<UUID, List<JournalLine>> lines = new HashMap<>();
    works.forEach(
        work ->
            lines.put(
                work.row().id(),
                cash == Account.UNAPPLIED_INSURANCE
                    ? List.of()
                    : Postings.unapplied(
                        payment, work.found().claim(), work.row().claim().paidCents())));
    Map<UUID, UUID> entries = post(payment, works, lines, work -> null);
    store.cancelled(works.stream().map(work -> work.found().original().id()).toList());
    store.link(
        works.stream()
            .map(work -> new Link(work.row().id(), null, work.found().original().id(), null))
            .toList());
    for (Work work : works) {
      count("cancelled");
      outcomes.put(
          work.row().id(),
          new Ended(
              new Result(
                  work.row().id(),
                  ClaimState.CANCELLED,
                  work.found().claim(),
                  entries.get(work.row().id()),
                  List.of(),
                  List.of())));
    }
  }

  private static List<Taken> taken(List<Work> works) {
    return works.stream()
        .map(
            work ->
                new Taken(
                    work.row().id(),
                    work.row().attempt(),
                    work.found().original().id(),
                    work.found().chargeLines(),
                    work.found().order()))
        .toList();
  }

  void undoMoves(Payment payment, String causeType, List<Taken> taken) {
    Map<UUID, Long> orderOfLine = new HashMap<>();
    taken.forEach(
        one -> one.chargeLines().forEach(line -> orderOfLine.merge(line, one.order(), Math::min)));
    Map<UUID, List<Later>> later = orderOfLine.isEmpty() ? Map.of() : store.laterMoves(orderOfLine);
    if (later.isEmpty()) {
      return;
    }
    Map<UUID, Entries> booked = store.entries(taken.stream().map(Taken::booked).toList());
    Set<Move> seen = new HashSet<>();
    List<Undone> undone = new ArrayList<>();
    for (Taken one : taken) {
      Entries entries = booked.get(one.booked());
      for (UUID line : one.chargeLines()) {
        List<Move> newer =
            later.getOrDefault(line, List.of()).stream()
                .filter(other -> other.order() > one.order())
                .map(Later::move)
                .filter(move -> !seen.contains(move))
                .toList();
        for (Move move :
            LineUndo.of(
                line, payment.payer(), entries == null ? List.of() : entries.lines(), newer)) {
          seen.add(move);
          undone.add(
              new Undone(
                  UUID.randomUUID(),
                  payment.practice(),
                  move,
                  causeType,
                  one.cause(),
                  one.attempt(),
                  null));
        }
      }
    }
    if (undone.isEmpty()) {
      return;
    }
    List<JournalStore.Posted> posted =
        journal.post(undone.stream().map(one -> entry(payment, one)).toList());
    store.undone(
        IntStream.range(0, undone.size())
            .mapToObj(at -> booked(undone.get(at), posted.get(at).id()))
            .toList());
  }

  private static Undone booked(Undone one, UUID entry) {
    return new Undone(
        one.id(), one.practice(), one.move(), one.causeType(), one.cause(), one.attempt(), entry);
  }

  private static JournalEntry entry(Payment payment, Undone one) {
    return new JournalEntry(
        payment.practice(),
        one.move().kind() == EntryKind.WRITE_OFF
            ? EntryKind.WRITE_OFF_UNDO
            : EntryKind.TRANSFER_UNDO,
        payment.day(),
        new Source(SourceType.LINE_UNDO, one.id(), 1),
        null,
        null,
        one.move().undone());
  }

  private List<Ended> book(
      Payment payment,
      List<Work> works,
      Map<UUID, List<JournalLine>> lines,
      Map<UUID, Entries> booked) {
    Map<UUID, UUID> entries = post(payment, works, lines, work -> newest(booked, work));
    store.reversed(works.stream().map(work -> work.found().original().id()).toList());
    store.link(
        works.stream()
            .map(work -> new Link(work.row().id(), work.found().original().id(), null, work.note()))
            .toList());
    List<UUID> waiting =
        works.stream()
            .filter(work -> !work.found().decidedLines().isEmpty())
            .map(work -> work.found().claim())
            .distinct()
            .toList();
    if (!waiting.isEmpty()) {
      store.lookAtCorrections(waiting, CORRECTION);
    }
    tell(payment, works, lines);
    return works.stream()
        .map(work -> new Ended(result(work, entries.get(work.row().id()))))
        .toList();
  }

  private Map<UUID, UUID> post(
      Payment payment,
      List<Work> works,
      Map<UUID, List<JournalLine>> lines,
      Function<Work, UUID> reversed) {
    List<Work> moving = works.stream().filter(one -> !lines.get(one.row().id()).isEmpty()).toList();
    List<JournalStore.Posted> posted =
        journal.post(
            moving.stream()
                .map(
                    work ->
                        new JournalEntry(
                            payment.practice(),
                            EntryKind.REMITTANCE_REVERSAL,
                            payment.day(),
                            new Source(
                                SourceType.CLAIM_POSTING, work.row().id(), work.row().attempt()),
                            reversed.apply(work),
                            null,
                            lines.get(work.row().id())))
                .toList());
    Map<UUID, UUID> entries = new HashMap<>();
    for (int at = 0; at < moving.size(); at++) {
      entries.put(moving.get(at).row().id(), posted.get(at).id());
    }
    return entries;
  }

  private static UUID newest(Map<UUID, Entries> booked, Work work) {
    Entries entries = booked.get(work.found().original().id());
    return entries == null ? null : entries.newest();
  }

  private static Result result(Work work, UUID entry) {
    return new Result(
        work.row().id(),
        entry == null && work.row().claim().paidCents() == 0
            ? ClaimState.NO_MONEY
            : ClaimState.POSTED,
        work.found().claim(),
        entry,
        work.found().chargeLines(),
        List.of());
  }

  private void tell(Payment payment, List<Work> works, Map<UUID, List<JournalLine>> lines) {
    Map<String, OurClaim> claims =
        postings.claims(
            payment.practice(),
            List.of(),
            works.stream().map(work -> work.found().claim()).distinct().toList());
    events.posted(
        payment,
        works.stream()
            .map(
                work ->
                    decision(
                        work,
                        claims.get(work.found().claim().toString()),
                        lines.get(work.row().id())))
            .toList());
  }

  private static Decision decision(Work work, OurClaim claim, List<JournalLine> lines) {
    boolean isUndecided = !work.found().decidedLines().isEmpty();
    List<UUID> told = isUndecided ? work.found().decidedLines() : work.found().chargeLines();
    return new Decision(
        work.row().id(),
        work.row().claim(),
        claim,
        claim.openCents(),
        claim.lines().stream()
            .filter(line -> told.contains(line.chargeLine()))
            .map(line -> takenBack(line, lines))
            .toList(),
        Kind.REVERSAL,
        isUndecided);
  }

  private static Decided takenBack(OurClaim.OurLine line, List<JournalLine> lines) {
    Map<Account, Long> parts = new HashMap<>();
    lines.stream()
        .filter(one -> line.chargeLine().equals(one.about().chargeLine()))
        .forEach(one -> parts.merge(one.account(), one.cents(), Math::addExact));
    return new Decided(
        line,
        parts.getOrDefault(Account.ERA_CLEARING, 0L)
            + parts.getOrDefault(Account.UNAPPLIED_INSURANCE, 0L),
        parts.getOrDefault(Account.CONTRACTUAL, 0L),
        parts.getOrDefault(Account.GOVERNMENT_REDUCTION, 0L),
        parts.getOrDefault(Account.AR_PATIENT, 0L),
        0,
        List.of(),
        List.of());
  }

  private void count(Payment payment, List<Work> mirrored) {
    boolean isUnexpected =
        mirrored.stream().anyMatch(work -> work.note() != null)
            && !store.mayOmitThePatientPart(payment.payer(), payment.day());
    mirrored.forEach(
        work ->
            count(
                work.note() == null
                    ? "posted"
                    : isUnexpected ? "pr_omitted_unexpected" : "pr_omitted"));
  }

  private void count(String result) {
    metrics.counter("cb.reversal", "result", result).increment();
  }
}
