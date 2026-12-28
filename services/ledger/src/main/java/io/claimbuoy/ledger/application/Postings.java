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
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Outcome;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Parked;
import io.claimbuoy.ledger.domain.posting.Reason;
import io.claimbuoy.ledger.domain.posting.RoleMap;
import io.claimbuoy.platform.audit.NotAudited;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class Postings {

  public static final int CHUNK = 100;

  private static final int MOST_PROVIDER_ENTRIES = 2_000;

  private static final Duration MONTH = Duration.ofDays(30);
  private static final Duration PATIENCE = Duration.ofMinutes(15);

  private static final String THE_JOURNAL =
      "The journal and the row of the posting keep what was booked and why.";

  private record Posting(Waiting row, OurClaim claim, Outcome outcome) {}

  private final PostingStore store;
  private final Journal journal;
  private final PostingEvents events;

  public Postings(PostingStore store, Journal journal, PostingEvents events) {
    this.store = store;
    this.journal = journal;
    this.events = events;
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
    Set<String> numbers = rows.stream().map(row -> row.claim().pcn()).collect(Collectors.toSet());
    store.holdClaims(payment.practice(), numbers, List.of());
    Map<String, OurClaim> known = store.claims(payment.practice(), numbers, List.of());
    Map<UUID, OurClaim> current = new HashMap<>();
    known.values().forEach(claim -> current.put(claim.id(), claim));
    RoleMap roles = store.roles(payment.payer());
    List<Posting> postings = new ArrayList<>();
    for (Waiting row : rows) {
      OurClaim claim = known.get(row.claim().pcn());
      OurClaim ours =
          claim == null || !claim.payer().equals(payment.payer()) ? null : current.get(claim.id());
      Outcome outcome =
          PostingPolicy.decide(row.claim(), ours, roles, Account.ERA_CLEARING, payment.id());
      if (outcome instanceof Booked booked) {
        ours = ours.after(booked.decisions());
        current.put(ours.id(), ours);
      }
      postings.add(new Posting(row, ours, outcome));
    }
    settle(payment, postings);
  }

  @NotAudited(because = THE_JOURNAL)
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void park(Payment payment, Waiting row) {
    settle(
        payment,
        List.of(new Posting(row, null, new Parked(Reason.HELD_BY_CHECK, List.of("FAILED")))));
  }

  private void settle(Payment payment, List<Posting> postings) {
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
        postings.stream().map(one -> result(one, booked.get(one.row().id()))).toList());
    List<NewException> exceptions = new ArrayList<>();
    List<Decision> decisions = new ArrayList<>();
    for (Posting one : postings) {
      switch (one.outcome()) {
        case Parked parked ->
            exceptions.add(
                new NewException(
                    one.row().id(),
                    null,
                    parked.reason(),
                    parked.codes(),
                    one.row().claim().paidCents()));
        case Booked done ->
            decisions.add(
                new Decision(
                    one.row().id(),
                    one.row().claim(),
                    one.claim(),
                    one.claim().openCents(),
                    done.decisions()));
      }
    }
    if (!exceptions.isEmpty()) {
      store.park(payment, exceptions);
    }
    if (!decisions.isEmpty()) {
      events.posted(payment, decisions);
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
      case Parked parked ->
          unapplied(
              payment,
              one.claim() == null ? null : one.claim().id(),
              one.row().claim().paidCents());
    };
  }

  private static List<JournalLine> unapplied(Payment payment, UUID claim, long cents) {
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
    UUID claim = one.claim() == null ? null : one.claim().id();
    return switch (one.outcome()) {
      case Parked parked -> new Result(one.row().id(), ClaimState.PARKED, claim, entry, List.of());
      case Booked booked ->
          new Result(
              one.row().id(),
              entry == null ? ClaimState.NO_MONEY : ClaimState.POSTED,
              claim,
              entry,
              booked.decisions().stream()
                  .map(Decided::line)
                  .map(OurClaim.OurLine::chargeLine)
                  .toList());
    };
  }

  @NotAudited(because = THE_JOURNAL)
  @Transactional
  public State finish(UUID remittance) {
    Payment payment = store.find(remittance).orElseThrow();
    if (payment.state() != State.POSTING) {
      return payment.state();
    }
    List<ProviderEntry> open = store.providerEntries(remittance, MOST_PROVIDER_ENTRIES);
    Map<UUID, JournalEntry> entries = new LinkedHashMap<>();
    open.stream()
        .filter(one -> one.cents() != 0)
        .forEach(
            one ->
                entries.put(
                    one.id(),
                    new JournalEntry(
                        payment.practice(),
                        EntryKind.PROVIDER_LEVEL,
                        payment.day(),
                        new Source(SourceType.PROVIDER_ADJUSTMENT, one.id(), 1),
                        null,
                        null,
                        unapplied(payment, null, Math.negateExact(one.cents())))));
    if (!entries.isEmpty()) {
      store.booked(post(entries));
      store.park(
          payment,
          open.stream()
              .filter(one -> entries.containsKey(one.id()))
              .map(
                  one ->
                      new NewException(
                          null,
                          one.id(),
                          Reason.PROVIDER_LEVEL,
                          List.of(one.reason()),
                          one.cents()))
              .toList());
    }
    return store.finish(remittance);
  }
}
