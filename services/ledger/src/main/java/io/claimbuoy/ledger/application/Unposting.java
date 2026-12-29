package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.ExceptionStore.Booking;
import io.claimbuoy.ledger.application.PostingEvents.Decision;
import io.claimbuoy.ledger.application.PostingEvents.Kind;
import io.claimbuoy.ledger.application.PostingEvents.Restored;
import io.claimbuoy.ledger.application.PostingEvents.Unposted;
import io.claimbuoy.ledger.application.PostingStore.ClaimState;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.ReversalStore.Entries;
import io.claimbuoy.ledger.application.Reversals.Taken;
import io.claimbuoy.ledger.application.UnpostStore.File;
import io.claimbuoy.ledger.application.UnpostStore.Row;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.ledger.domain.posting.OurClaim;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.PostingPolicy;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import io.claimbuoy.ledger.domain.posting.Reversal;
import io.claimbuoy.ledger.domain.posting.RoleMap;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Problems;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

public class Unposting {

  public static final int CHUNK = 500;
  private static final String UNPOST = "UNPOST";

  record Subject(Row row, List<JournalLine> lines, UUID entry) {
    Subject {
      lines = List.copyOf(lines);
    }

    long movedCents() {
      return lines.stream()
          .filter(line -> line.account() == Account.AR_INSURANCE)
          .mapToLong(line -> Math.abs(line.cents()))
          .sum();
    }
  }

  private final UnpostStore store;
  private final ReversalStore reversed;
  private final PostingStore postings;
  private final ExceptionStore exceptions;
  private final Reversals reversals;
  private final ProviderLevels providerLevels;
  private final Journal journal;
  private final PostingEvents events;

  public Unposting(
      UnpostStore store,
      ReversalStore reversed,
      PostingStore postings,
      ExceptionStore exceptions,
      Reversals reversals,
      ProviderLevels providerLevels,
      Journal journal,
      PostingEvents events) {
    this.store = store;
    this.reversed = reversed;
    this.postings = postings;
    this.exceptions = exceptions;
    this.reversals = reversals;
    this.providerLevels = providerLevels;
    this.journal = journal;
    this.events = events;
  }

  Subject claim(UUID posting) {
    Row seen = one(posting);
    postings.holdClaims(
        seen.payment().practice(), List.of(), Stream.ofNullable(seen.claim()).toList());
    reversed.holdPostings(Stream.of(posting, seen.reverses()).filter(Objects::nonNull).toList());
    Row row = one(posting);
    if (row.state() == ClaimState.CANCELLED) {
      throw conflict(
          "cancelled-pair",
          "The payer took this claim back before it was posted. It goes only with its file.");
    }
    refuseWhenBuiltOn(store.builtOnClaim(posting));
    if (!row.isStanding() || !row.payment().state().isBooked()) {
      throw notPosted();
    }
    Entries booked = reversed.entries(List.of(posting)).get(posting);
    return booked == null
        ? new Subject(row, List.of(), null)
        : new Subject(
            row,
            Reversal.mirror(booked.lines(), Account.UNAPPLIED_INSURANCE, row.payment().id()),
            booked.newest());
  }

  private Row one(UUID posting) {
    return store.rows(List.of(posting)).stream().findFirst().orElseThrow(Problems::notFound);
  }

  void undo(Subject subject, String reason) {
    Row row = subject.row();
    undoMoves(row.payment(), List.of(row));
    UUID entry =
        subject.lines().isEmpty()
            ? null
            : journal
                .post(List.of(entry(row, subject.entry(), reason, subject.lines())))
                .getFirst()
                .id();
    store.parked(row, entry);
    Map<UUID, Row> originals = originals(List.of(row));
    if (!originals.isEmpty()) {
      reversed.restored(originals.keySet());
    }
    follow(List.of(row), originals);
  }

  File file(UUID remittance) {
    Payment payment = postings.find(remittance).orElseThrow(Problems::notFound);
    postings.holdClaims(payment.practice(), List.of(), store.holdExceptions(remittance));
    File file = store.holdFile(remittance).orElseThrow(Problems::notFound);
    if (!file.payment().state().isBooked()) {
      throw notPosted();
    }
    if (file.hasDeposit()) {
      throw conflict(
          "deposit-matched", "This payment is matched with a deposit. Take the match back first.");
    }
    refuseWhenBuiltOn(store.builtOnFile(remittance));
    refuseWhenBuiltOn(store.settledBy(remittance));
    return file;
  }

  void begin(File file, String reason) {
    store.begin(file.payment().id(), reason);
    events.ready(List.of(file.payment().id()));
  }

  @NotAudited(because = "Two people asked for it, and that is recorded. The journal keeps it.")
  @Transactional
  public boolean undoNext(UUID remittance) {
    Optional<String> reason = store.holdBegun(remittance);
    if (reason.isEmpty()) {
      return false;
    }
    List<Row> rows = store.next(remittance, CHUNK);
    if (rows.isEmpty()) {
      providerLevels.unpost(postings.find(remittance).orElseThrow(), reason.get());
      store.end(remittance);
      return false;
    }
    hold(rows);
    phases(rows).forEach(phase -> undo(phase, reason.get()));
    return true;
  }

  private void hold(List<Row> rows) {
    List<UUID> partners =
        rows.stream()
            .flatMap(row -> Stream.of(row.reverses(), row.cancels()))
            .filter(Objects::nonNull)
            .toList();
    if (!partners.isEmpty()) {
      reversed.holdExceptions(partners);
    }
    postings.holdClaims(rows.getFirst().payment().practice(), List.of(), claims(rows));
    if (!partners.isEmpty()) {
      reversed.holdPostings(partners);
    }
  }

  private static List<UUID> claims(List<Row> rows) {
    return rows.stream().map(Row::claim).filter(Objects::nonNull).distinct().toList();
  }

  private static Collection<List<Row>> phases(List<Row> rows) {
    Map<UUID, Integer> last = new HashMap<>();
    Map<Integer, List<Row>> phases = new TreeMap<>();
    for (Row row : rows) {
      int phase = row.order() == null ? 0 : last.merge(row.claim(), 1, Integer::sum);
      phases.computeIfAbsent(phase, none -> new ArrayList<>()).add(row);
    }
    return phases.values();
  }

  private void undo(List<Row> rows, String reason) {
    Payment payment = rows.getFirst().payment();
    List<UUID> ids = rows.stream().map(Row::id).toList();
    undoMoves(payment, rows);
    Map<UUID, Entries> booked = reversed.entries(ids);
    List<JournalEntry> entries = new ArrayList<>();
    for (Row row : rows) {
      if (booked.containsKey(row.id())) {
        List<JournalLine> lines = Reversal.whole(booked.get(row.id()).lines(), payment.id());
        if (!lines.isEmpty()) {
          entries.add(
              entry(row, row.isStanding() ? booked.get(row.id()).newest() : null, reason, lines));
        }
      }
    }
    journal.post(entries);
    store.undone(ids);
    Map<UUID, Row> originals = originals(rows);
    if (!originals.isEmpty()) {
      reversed.restored(originals.keySet());
    }
    List<UUID> cancelled = rows.stream().map(Row::cancels).filter(Objects::nonNull).toList();
    if (!cancelled.isEmpty()) {
      store.back(
          store.rows(cancelled).stream()
              .filter(row -> !row.payment().id().equals(payment.id()))
              .map(Row::id)
              .toList());
    }
    follow(rows.stream().filter(row -> row.order() != null).toList(), originals);
  }

  private Map<UUID, Row> originals(List<Row> rows) {
    List<UUID> ids = rows.stream().map(Row::reverses).filter(Objects::nonNull).toList();
    return ids.isEmpty()
        ? Map.of()
        : store.rows(ids).stream().collect(Collectors.toMap(Row::id, Function.identity()));
  }

  private void undoMoves(Payment payment, List<Row> rows) {
    reversals.undoMoves(
        payment,
        UNPOST,
        rows.stream()
            .filter(row -> row.order() != null)
            .map(
                row -> new Taken(row.id(), row.attempt(), row.id(), row.chargeLines(), row.order()))
            .toList());
  }

  private static JournalEntry entry(
      Row row, UUID reverses, String reason, List<JournalLine> lines) {
    return new JournalEntry(
        row.payment().practice(),
        EntryKind.UNPOST,
        row.payment().day(),
        new Source(SourceType.CLAIM_POSTING, row.id(), row.attempt()),
        reverses,
        reason,
        lines);
  }

  private void follow(List<Row> undone, Map<UUID, Row> originals) {
    if (undone.isEmpty()) {
      return;
    }
    Payment payment = undone.getFirst().payment();
    List<UUID> ids = claims(undone);
    reversed.lookAtCorrections(ids, Reversals.CORRECTION);
    Map<String, OurClaim> claims = postings.claims(payment.practice(), List.of(), ids);
    events.unposted(
        undone.stream()
            .filter(row -> row.reverses() == null)
            .map(row -> unposted(row, claims.get(row.claim().toString())))
            .toList());
    List<Row> restored =
        undone.stream()
            .filter(row -> row.reverses() != null)
            .map(row -> originals.get(row.reverses()))
            .filter(original -> !original.decidedLines().isEmpty())
            .toList();
    if (!restored.isEmpty()) {
      Map<UUID, Booking> booked = exceptions.booked(claims(restored));
      RoleMap roles = postings.roles(payment.payer());
      events.restored(
          restored.stream()
              .map(row -> restored(row, claims.get(row.claim().toString()), roles, booked))
              .toList());
    }
  }

  private static Unposted unposted(Row row, OurClaim claim) {
    return new Unposted(
        row.payment(),
        row.id(),
        claim.id(),
        !row.decidedLines().isEmpty(),
        claim.openCents(),
        claim.lines().stream()
            .filter(line -> row.decidedLines().contains(line.chargeLine()))
            .map(OurLine::id)
            .toList());
  }

  private static Restored restored(
      Row row, OurClaim claim, RoleMap roles, Map<UUID, Booking> booked) {
    PaidClaim paid = PostingExceptions.pointed(row.file(), claim, row.lines());
    Map<UUID, Decided> figures =
        PostingPolicy.figures(paid, claim, roles).stream()
            .collect(Collectors.toMap(one -> one.line().id(), Function.identity()));
    return new Restored(
        row.payment(),
        new Decision(
            row.id(),
            row.file(),
            claim,
            claim.openCents(),
            claim.lines().stream()
                .filter(line -> row.chargeLines().contains(line.chargeLine()))
                .map(line -> decided(line, figures.get(line.id()), booked.get(line.chargeLine())))
                .toList(),
            Kind.RESTORED,
            false));
  }

  private static Decided decided(OurLine line, Decided figure, Booking booked) {
    return new Decided(
        line,
        booked == null ? 0 : booked.paidCents(),
        booked == null ? 0 : booked.contractCents(),
        booked == null ? 0 : booked.governmentCents(),
        booked == null ? 0 : booked.patientCents(),
        figure == null ? 0 : figure.deniedCents(),
        figure == null ? List.of() : figure.deniedCodes(),
        figure == null ? List.of() : figure.adjustments());
  }

  private static void refuseWhenBuiltOn(List<String> files) {
    if (!files.isEmpty()) {
      throw conflict(
          "posted-later",
          "Something posted later stands on this. Unpost it first, in the payment "
              + String.join(", ", files)
              + ".");
    }
  }

  private static ErrorResponseException notPosted() {
    return conflict("not-posted", "This is not posted, so there is nothing to unpost.");
  }

  private static ErrorResponseException conflict(String code, String detail) {
    return Problems.refusal(HttpStatus.CONFLICT, code, detail);
  }
}
