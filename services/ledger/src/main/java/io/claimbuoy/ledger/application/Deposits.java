package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.DepositStore.Fresh;
import io.claimbuoy.ledger.application.DepositStore.Kept;
import io.claimbuoy.ledger.application.DepositStore.Paid;
import io.claimbuoy.ledger.application.DepositStore.Pair;
import io.claimbuoy.ledger.application.DepositStore.State;
import io.claimbuoy.ledger.application.JournalReads.Place;
import io.claimbuoy.ledger.application.PostingReads.Shown;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

public class Deposits {

  private static final int MOST_AT_ONCE = 500;
  private static final int MOST_CANDIDATES = 20;
  private static final int SHORTEST_REASON = 10;
  private static final int LONGEST_REASON = 500;
  private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

  public record BadRow(long line, String detail) {}

  public record Loaded(int rows, int added, int matched, List<BadRow> bad) {
    public Loaded {
      bad = List.copyOf(bad);
    }
  }

  private final DepositStore store;
  private final PostingReads postings;
  private final PracticeDays practices;
  private final Journal journal;
  private final MoneyEvents events;
  private final Audit audit;
  private final Clock clock;

  public Deposits(
      DepositStore store,
      PostingReads postings,
      PracticeDays practices,
      Journal journal,
      MoneyEvents events,
      Audit audit,
      Clock clock) {
    this.store = store;
    this.postings = postings;
    this.practices = practices;
    this.journal = journal;
    this.events = events;
    this.audit = audit;
    this.clock = clock;
  }

  @Transactional(readOnly = true)
  public Page<Kept> page(UUID practice, State state, Integer limit, String cursor) {
    int size = Page.size(limit);
    return Page.of(
        store.page(practice, state, Place.of(cursor), size + 1),
        size,
        one -> one.day() + " " + one.id());
  }

  @Transactional(readOnly = true)
  public List<Shown> candidates(UUID id) {
    Kept deposit = found(id);
    return deposit.state() == State.MATCHED
        ? List.of()
        : postings.candidates(
            deposit.practice(),
            deposit.cents(),
            deposit.reference(),
            deposit.day(),
            MOST_CANDIDATES);
  }

  @Audited(AuditAction.DEPOSIT_ADDED)
  @Transactional
  public Kept add(UUID practice, Fresh deposit) {
    Optional<LocalDate> today =
        Optional.ofNullable(practice).flatMap(one -> practices.today(one, clock.instant()));
    new Faults()
        .unless(today.isPresent(), "#/practiceId", "Choose one of your practices.")
        .unless(
            deposit.hasDay(today.orElse(LocalDate.MAX)),
            "#/depositDate",
            "Choose a day from 1990 until today.")
        .unless(deposit.hasCents(), "#/cents", "Write an amount from 0.01 to 99,999,999.99.")
        .unless(
            deposit.hasReference(),
            "#/reference",
            "Write 1 to 50 characters without a space at the ends.")
        .raise();
    store.hold();
    List<UUID> added = store.add(practice, List.of(deposit));
    if (added.isEmpty()) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "deposit-known",
          "This deposit is written down already, with the same day, amount and number.");
    }
    matchAll();
    Kept kept = found(added.getFirst());
    audit.note(AuditSubject.DEPOSIT, kept.id(), practice).with(AuditField.STATUS, kept.state());
    return kept;
  }

  @Audited(AuditAction.DEPOSITS_LOADED)
  @Transactional
  public Loaded load(UUID practice, InputStream content) {
    LocalDate today = practices.today(practice, clock.instant()).orElseThrow(Problems::notFound);
    DepositFile file = DepositFile.read(content, today);
    if (!file.bad().isEmpty()) {
      audit.unchanged();
      return new Loaded(0, 0, 0, file.bad());
    }
    store.hold();
    Set<UUID> added = new HashSet<>(store.add(practice, file.rows()));
    int matched = (int) matchAll().stream().map(Pair::deposit).filter(added::contains).count();
    audit.note(AuditSubject.PRACTICE, practice, practice).with(AuditField.COUNT, added.size());
    return new Loaded(file.rows().size(), added.size(), matched, List.of());
  }

  @NotAudited(because = "Nobody asked for it. The journal and the row keep what was booked.")
  @Transactional
  public void match() {
    store.hold();
    matchAll();
  }

  private List<Pair> matchAll() {
    List<Pair> pairs = store.pairs(MOST_AT_ONCE);
    book(pairs);
    return pairs;
  }

  @Audited(AuditAction.DEPOSIT_MATCHED)
  @Transactional
  public Kept match(UUID id, UUID remittance) {
    store.hold();
    Kept deposit = found(id);
    if (deposit.state() == State.MATCHED) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "deposit-matched", "This deposit has its payment already.");
    }
    Optional<Shown> wanted = remittance == null ? Optional.empty() : postings.find(remittance);
    new Faults()
        .unless(
            wanted
                .filter(one -> one.practice().equals(deposit.practice()))
                .filter(Shown::waitsForDeposit)
                .filter(one -> one.totalCents() == deposit.cents())
                .isPresent(),
            "#/remittanceId",
            "Choose a booked payment of the same amount that has no deposit.")
        .raise();
    book(List.of(pair(deposit, remittance, wanted.orElseThrow().payer())));
    note(deposit, "MATCHED");
    return found(id);
  }

  @Audited(AuditAction.DEPOSIT_UNMATCHED)
  @Transactional
  public Kept unmatch(UUID id, String reason) {
    new Faults()
        .text(reason, "#/reason", SHORTEST_REASON, LONGEST_REASON)
        .unless(
            reason == null || !CONTROL.matcher(reason).find(),
            "#/reason",
            "Write one line of text.")
        .raise();
    store.hold();
    Kept deposit = found(id);
    if (deposit.state() == State.OPEN) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "deposit-open", "This deposit has no payment to take back.");
    }
    Paid paid = deposit.paid();
    JournalEntry mirror =
        entry(pair(deposit, paid.remittance(), paid.payer()))
            .mirror(deposit.entry(), EntryKind.DEPOSIT_UNMATCH, deposit.day());
    journal.post(
        List.of(
            new JournalEntry(
                mirror.practice(),
                mirror.kind(),
                mirror.day(),
                mirror.source(),
                mirror.reverses(),
                reason,
                mirror.lines())));
    store.open(id);
    note(deposit, "OPEN");
    return found(id);
  }

  private void note(Kept deposit, String state) {
    audit
        .note(AuditSubject.DEPOSIT, deposit.id(), deposit.practice())
        .with(AuditField.STATUS, state)
        .with(AuditField.REASON, "OPEN".equals(state) ? "given" : null);
  }

  private void book(List<Pair> pairs) {
    if (pairs.isEmpty()) {
      return;
    }
    List<JournalStore.Posted> posted = journal.post(pairs.stream().map(Deposits::entry).toList());
    Map<Pair, UUID> entries = new LinkedHashMap<>();
    for (int at = 0; at < pairs.size(); at++) {
      entries.put(pairs.get(at), posted.get(at).id());
    }
    store.match(entries);
    events.matched(pairs);
  }

  private static Pair pair(Kept deposit, UUID remittance, UUID payer) {
    return new Pair(
        deposit.id(),
        deposit.attempt(),
        deposit.practice(),
        deposit.day(),
        deposit.cents(),
        remittance,
        payer);
  }

  private static JournalEntry entry(Pair pair) {
    Dimensions about =
        new Dimensions(null, null, null, pair.payer(), null, pair.remittance(), null);
    return new JournalEntry(
        pair.practice(),
        EntryKind.DEPOSIT,
        pair.day(),
        new Source(SourceType.DEPOSIT, pair.deposit(), pair.attempt()),
        null,
        null,
        List.of(
            new JournalLine(Account.BANK, pair.cents(), about),
            new JournalLine(Account.ERA_CLEARING, -pair.cents(), about)));
  }

  private Kept found(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }
}
