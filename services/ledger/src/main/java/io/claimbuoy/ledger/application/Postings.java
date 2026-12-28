package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.PostingEvents.Decision;
import io.claimbuoy.ledger.application.PostingStore.Backlog;
import io.claimbuoy.ledger.application.PostingStore.ClaimState;
import io.claimbuoy.ledger.application.PostingStore.NewException;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.application.PostingStore.Result;
import io.claimbuoy.ledger.application.PostingStore.Share;
import io.claimbuoy.ledger.application.PostingStore.StagedClaim;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.application.PostingStore.Waiting;
import io.claimbuoy.ledger.application.Reversals.Ended;
import io.claimbuoy.ledger.application.Reversals.Left;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.ledger.domain.posting.OurClaim;
import io.claimbuoy.ledger.domain.posting.PostingPolicy;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Booked;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Outcome;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Parked;
import io.claimbuoy.ledger.domain.posting.Reason;
import io.claimbuoy.ledger.domain.posting.RoleMap;
import io.claimbuoy.platform.audit.NotAudited;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class Postings {

  public static final int CHUNK = 100;

  private static final Duration MONTH = Duration.ofDays(30);
  private static final Duration PATIENCE = Duration.ofMinutes(15);

  private static final String THE_JOURNAL =
      "The journal and the row of the posting keep what was booked and why.";

  private record Posting(Waiting row, UUID claim, Outcome outcome) {}

  private final PostingStore store;
  private final Journal journal;
  private final PostingEvents events;
  private final Reversals reversals;
  private final ProviderLevels providerLevels;

  public Postings(
      PostingStore store,
      Journal journal,
      PostingEvents events,
      Reversals reversals,
      ProviderLevels providerLevels) {
    this.store = store;
    this.journal = journal;
    this.events = events;
    this.reversals = reversals;
    this.providerLevels = providerLevels;
  }

  @NotAudited(because = "An event of another service. The staged rows are its copy.")
  @Transactional(propagation = Propagation.MANDATORY)
  public void stage(
      List<Payment> payments,
      List<ProviderEntry> entries,
      List<StagedClaim> claims,
      Set<UUID> told) {
    if (!payments.isEmpty()) {
      store.open(payments, entries);
    }
    if (!claims.isEmpty()) {
      store.stage(claims);
    }
    if (!told.isEmpty()) {
      store.told(told);
    }
    Set<UUID> touched =
        Stream.concat(told.stream(), claims.stream().map(StagedClaim::remittance))
            .collect(Collectors.toSet());
    if (!touched.isEmpty()) {
      events.ready(store.ready(touched));
    }
  }

  @Transactional(readOnly = true)
  public Backlog backlog() {
    return store.backlog(PATIENCE);
  }

  @Transactional(readOnly = true)
  public Share share() {
    return store.share(MONTH);
  }

  @Transactional(readOnly = true)
  public Payment payment(UUID remittance) {
    return store.find(remittance).orElseThrow();
  }

  @Transactional(readOnly = true)
  public List<Waiting> waiting(UUID remittance, int after) {
    return store.waiting(remittance, after, CHUNK);
  }

  @NotAudited(because = THE_JOURNAL)
  @Transactional(propagation = Propagation.MANDATORY)
  public void post(Payment payment, List<Waiting> rows) {
    reversals.hold(
        payment,
        rows.stream().filter(row -> row.claim().isReversal()).map(Waiting::id).toList(),
        rows.stream().map(row -> row.claim().pcn()).collect(Collectors.toSet()),
        Set.of());
    for (List<Waiting> phase : phases(rows)) {
      if (phase.getFirst().claim().isReversal()) {
        takeBack(payment, phase);
      } else {
        decide(payment, phase);
      }
    }
  }

  private static Collection<List<Waiting>> phases(List<Waiting> rows) {
    Map<String, Integer> last = new HashMap<>();
    Map<Integer, List<Waiting>> phases = new TreeMap<>();
    for (Waiting row : rows) {
      List<String> keys =
          Stream.of("pcn:" + row.claim().pcn(), "payer:" + row.claim().payerClaimNumber())
              .filter(key -> !key.endsWith(":null"))
              .toList();
      int at = keys.stream().mapToInt(key -> last.getOrDefault(key, 0)).max().orElse(0);
      int phase = at % 2 == (row.claim().isReversal() ? 1 : 0) ? at : at + 1;
      keys.forEach(key -> last.put(key, phase));
      phases.computeIfAbsent(phase, none -> new ArrayList<>()).add(row);
    }
    return phases.values();
  }

  private void takeBack(Payment payment, List<Waiting> rows) {
    List<Posting> left = new ArrayList<>();
    List<Result> ended = new ArrayList<>();
    List<Reversals.Outcome> outcomes = reversals.take(payment, rows, Account.ERA_CLEARING, null);
    for (int at = 0; at < rows.size(); at++) {
      switch (outcomes.get(at)) {
        case Ended done -> ended.add(done.result());
        case Left open ->
            left.add(new Posting(rows.get(at), open.claim(), new Parked(open.reason(), List.of())));
      }
    }
    settle(payment, left, ended);
  }

  private void decide(Payment payment, List<Waiting> rows) {
    Set<String> numbers = rows.stream().map(row -> row.claim().pcn()).collect(Collectors.toSet());
    Map<String, OurClaim> known = store.claims(payment.practice(), numbers, List.of());
    Map<UUID, OurClaim> current = new HashMap<>();
    known.values().forEach(claim -> current.put(claim.id(), claim));
    RoleMap roles = store.roles(payment.payer());
    List<Posting> postings = new ArrayList<>();
    List<Decision> decisions = new ArrayList<>();
    for (Waiting row : rows) {
      OurClaim claim = known.get(row.claim().pcn());
      OurClaim ours =
          claim == null || !claim.payer().equals(payment.payer()) ? null : current.get(claim.id());
      Outcome outcome =
          PostingPolicy.decide(row.claim(), ours, roles, Account.ERA_CLEARING, payment.id());
      if (outcome instanceof Booked booked) {
        ours = ours.after(booked.decisions());
        current.put(ours.id(), ours);
        decisions.add(
            Decision.of(row.id(), row.claim(), ours, ours.openCents(), booked.decisions()));
      }
      postings.add(new Posting(row, ours == null ? null : ours.id(), outcome));
    }
    settle(payment, postings, List.of());
    reversals.tell(payment, decisions);
  }

  @NotAudited(because = THE_JOURNAL)
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void park(Payment payment, Waiting row) {
    settle(
        payment,
        List.of(new Posting(row, null, new Parked(Reason.HELD_BY_CHECK, List.of("FAILED")))),
        List.of());
  }

  private void settle(Payment payment, List<Posting> postings, List<Result> ended) {
    Map<UUID, JournalEntry> entries = new LinkedHashMap<>();
    for (Posting one : postings) {
      List<JournalLine> lines = lines(payment, one);
      if (!lines.isEmpty()) {
        entries.put(one.row().id(), entry(payment, one.row(), lines));
      }
    }
    Map<UUID, UUID> booked = post(entries);
    store.settle(
        payment.id(),
        Stream.concat(
                postings.stream().map(one -> result(one, booked.get(one.row().id()))),
                ended.stream())
            .toList());
    List<NewException> exceptions = new ArrayList<>();
    for (Posting one : postings) {
      if (one.outcome() instanceof Parked parked) {
        exceptions.add(
            new NewException(
                one.row().id(),
                null,
                parked.reason(),
                parked.codes(),
                one.row().claim().paidCents()));
      }
    }
    if (!exceptions.isEmpty()) {
      store.park(payment, exceptions);
    }
  }

  private Map<UUID, UUID> post(Map<UUID, JournalEntry> entries) {
    Map<UUID, UUID> booked = new HashMap<>();
    if (!entries.isEmpty()) {
      List<UUID> rows = List.copyOf(entries.keySet());
      List<JournalStore.Posted> posted = journal.post(List.copyOf(entries.values()));
      for (int at = 0; at < rows.size(); at++) {
        booked.put(rows.get(at), posted.get(at).id());
      }
    }
    return booked;
  }

  private static List<JournalLine> lines(Payment payment, Posting one) {
    return switch (one.outcome()) {
      case Booked booked -> booked.lines();
      case Parked parked -> unapplied(payment, one.claim(), one.row().claim().paidCents());
    };
  }

  static List<JournalLine> unapplied(Payment payment, UUID claim, long cents) {
    if (cents == 0) {
      return List.of();
    }
    Dimensions about = new Dimensions(null, null, claim, payment.payer(), null, payment.id(), null);
    return List.of(
        new JournalLine(Account.ERA_CLEARING, cents, about),
        new JournalLine(Account.UNAPPLIED_INSURANCE, -cents, about));
  }

  private static JournalEntry entry(Payment payment, Waiting row, List<JournalLine> lines) {
    return new JournalEntry(
        payment.practice(),
        EntryKind.REMITTANCE,
        payment.day(),
        new Source(SourceType.CLAIM_POSTING, row.id(), row.attempt()),
        null,
        null,
        lines);
  }

  private static Result result(Posting one, UUID entry) {
    return switch (one.outcome()) {
      case Parked parked ->
          new Result(one.row().id(), ClaimState.PARKED, one.claim(), entry, List.of(), List.of());
      case Booked booked -> {
        List<UUID> lines =
            booked.decisions().stream().map(decided -> decided.line().chargeLine()).toList();
        yield new Result(
            one.row().id(),
            entry == null ? ClaimState.NO_MONEY : ClaimState.POSTED,
            one.claim(),
            entry,
            lines,
            lines);
      }
    };
  }

  @NotAudited(because = THE_JOURNAL)
  @Transactional
  public State finish(UUID remittance) {
    Payment payment = store.find(remittance).orElseThrow();
    if (payment.state() != State.POSTING) {
      return payment.state();
    }
    providerLevels.book(payment);
    return store.finish(remittance);
  }
}
