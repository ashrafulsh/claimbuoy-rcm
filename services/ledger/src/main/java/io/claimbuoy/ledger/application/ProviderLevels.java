package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.application.ProviderLevelStore.Carried;
import io.claimbuoy.ledger.application.ProviderLevelStore.EntryState;
import io.claimbuoy.ledger.application.ProviderLevelStore.Sorted;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.ProviderLevel;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.ledger.domain.posting.Reversal;
import io.claimbuoy.platform.audit.NotAudited;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class ProviderLevels {

  private static final Duration CARRY_PATIENCE = Duration.ofDays(45);
  private static final int MOST_AT_ONCE = 100;
  private static final int MOST_ENTRIES = 2_000;
  private static final String THE_JOURNAL =
      "Nobody asked for it. The journal and the row of the entry keep what was booked.";

  private final ProviderLevelStore store;
  private final PostingStore postings;
  private final Journal journal;

  public ProviderLevels(ProviderLevelStore store, PostingStore postings, Journal journal) {
    this.store = store;
    this.postings = postings;
    this.journal = journal;
  }

  @NotAudited(because = THE_JOURNAL)
  @Transactional(propagation = Propagation.MANDATORY)
  public void book(Payment payment) {
    List<ProviderEntry> entries = postings.providerEntries(payment.id(), MOST_ENTRIES);
    if (!entries.isEmpty()) {
      sort(payment, entries, EntryKind.PROVIDER_LEVEL, Account.ERA_CLEARING);
    }
  }

  @Transactional(readOnly = true)
  public List<UUID> parked() {
    return store.parked(MOST_AT_ONCE);
  }

  @NotAudited(because = THE_JOURNAL)
  @Transactional
  public void move(UUID remittance) {
    List<ProviderEntry> entries = store.holdParked(remittance, MOST_ENTRIES);
    Payment payment = postings.find(remittance).orElseThrow();
    if (!entries.isEmpty() && !payment.state().isLeaving()) {
      sort(payment, entries, EntryKind.PROVIDER_LEVEL_MOVE, Account.UNAPPLIED_INSURANCE);
      store.moved(remittance, entries.stream().map(ProviderEntry::id).toList());
    }
  }

  @NotAudited(because = "It opens and closes tasks and moves no money.")
  @Transactional
  public void lookAtCarried() {
    store.lookAtCarried(CARRY_PATIENCE);
  }

  void unpost(Payment payment, String reason) {
    Map<UUID, List<JournalLine>> standing = store.standing(payment.id(), MOST_ENTRIES);
    List<JournalEntry> entries = new ArrayList<>();
    standing.forEach(
        (entry, lines) -> {
          List<JournalLine> back = Reversal.whole(lines, payment.id());
          if (!back.isEmpty()) {
            entries.add(
                new JournalEntry(
                    payment.practice(),
                    EntryKind.UNPOST,
                    payment.day(),
                    new Source(SourceType.PROVIDER_ADJUSTMENT, entry, 1),
                    null,
                    reason,
                    back));
          }
        });
    journal.post(entries);
    store.unposted(payment);
    store.lastTakeback(payment).ifPresent(subject -> store.lookAtTakebacks(payment, subject));
  }

  @Transactional(readOnly = true)
  public long inReview() {
    return store.inReview();
  }

  private void sort(Payment payment, List<ProviderEntry> entries, EntryKind kind, Account from) {
    Map<UUID, UUID> booked = post(payment, entries, kind, from);
    store.sort(payment, entries.stream().map(one -> sorted(one, booked.get(one.id()))).toList());
    List<ProviderEntry> carried = of(entries, ProviderLevel.CARRY_FORWARD, one -> one.cents() < 0);
    if (!carried.isEmpty()) {
      store.carry(payment, carried);
    }
    List<ProviderEntry> back = of(entries, ProviderLevel.CARRY_FORWARD, one -> one.cents() > 0);
    if (!back.isEmpty()) {
      store.carriedBack(payment.id(), matched(back, store.holdCarried(payment, MOST_ENTRIES)));
    }
    List<ProviderEntry> taken = of(entries, ProviderLevel.RECOVERY, one -> one.cents() != 0);
    if (!taken.isEmpty()) {
      store.lookAtTakebacks(
          payment,
          taken.stream().filter(one -> one.cents() > 0).findFirst().orElse(taken.getFirst()).id());
    }
  }

  private static List<ProviderEntry> of(
      List<ProviderEntry> entries, ProviderLevel level, Predicate<ProviderEntry> wanted) {
    return entries.stream()
        .filter(one -> ProviderLevel.of(one.reason()) == level)
        .filter(wanted)
        .toList();
  }

  private Map<UUID, UUID> post(
      Payment payment, List<ProviderEntry> entries, EntryKind kind, Account from) {
    List<ProviderEntry> moving = entries.stream().filter(one -> one.cents() != 0).toList();
    List<JournalStore.Posted> posted =
        journal.post(moving.stream().map(one -> entry(payment, one, kind, from)).toList());
    Map<UUID, UUID> booked = new HashMap<>();
    for (int at = 0; at < moving.size(); at++) {
      booked.put(moving.get(at).id(), posted.get(at).id());
    }
    return booked;
  }

  private static JournalEntry entry(
      Payment payment, ProviderEntry one, EntryKind kind, Account from) {
    Dimensions about = new Dimensions(null, null, null, payment.payer(), null, payment.id(), null);
    return new JournalEntry(
        payment.practice(),
        kind,
        payment.day(),
        new Source(SourceType.PROVIDER_ADJUSTMENT, one.id(), 1),
        null,
        null,
        List.of(
            new JournalLine(from, Math.negateExact(one.cents()), about),
            new JournalLine(ProviderLevel.of(one.reason()).account(), one.cents(), about)));
  }

  private static Sorted sorted(ProviderEntry one, UUID entry) {
    ProviderLevel level = ProviderLevel.of(one.reason());
    if (one.cents() == 0
        || level == ProviderLevel.CARRY_FORWARD
        || level == ProviderLevel.INTEREST) {
      return new Sorted(one.id(), entry, null, EntryState.DONE);
    }
    return level == ProviderLevel.RECOVERY
        ? new Sorted(one.id(), entry, one.reference(), EntryState.OPEN)
        : new Sorted(one.id(), entry, null, EntryState.REVIEW);
  }

  private static List<UUID> matched(List<ProviderEntry> back, List<Carried> oldestFirst) {
    List<Carried> open = new ArrayList<>(oldestFirst);
    List<ProviderEntry> unmatched = new ArrayList<>();
    List<UUID> matched = new ArrayList<>();
    for (ProviderEntry one : back) {
      Optional<Carried> same =
          open.stream()
              .filter(other -> other.cents() == one.cents())
              .filter(other -> other.trace().equals(one.reference()))
              .findFirst();
      same.ifPresentOrElse(
          other -> {
            open.remove(other);
            matched.add(other.id());
          },
          () -> unmatched.add(one));
    }
    for (ProviderEntry one : unmatched) {
      open.stream()
          .filter(other -> other.cents() == one.cents())
          .findFirst()
          .ifPresent(
              other -> {
                open.remove(other);
                matched.add(other.id());
              });
    }
    return matched;
  }
}
