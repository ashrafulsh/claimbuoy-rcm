package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.ExceptionStore.Booking;
import io.claimbuoy.ledger.application.ExceptionStore.Candidate;
import io.claimbuoy.ledger.application.ExceptionStore.Group;
import io.claimbuoy.ledger.application.ExceptionStore.Known;
import io.claimbuoy.ledger.application.ExceptionStore.Place;
import io.claimbuoy.ledger.application.ExceptionStore.Row;
import io.claimbuoy.ledger.application.ExceptionStore.Solved;
import io.claimbuoy.ledger.application.ExceptionStore.StillOpen;
import io.claimbuoy.ledger.application.ExceptionStore.Wanted;
import io.claimbuoy.ledger.application.PostingEvents.Decision;
import io.claimbuoy.ledger.application.PostingStore.ClaimState;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.Result;
import io.claimbuoy.ledger.application.Reversals.Ended;
import io.claimbuoy.ledger.application.Reversals.Left;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import io.claimbuoy.ledger.domain.posting.ByHand;
import io.claimbuoy.ledger.domain.posting.ByHand.Fault;
import io.claimbuoy.ledger.domain.posting.ByHand.Refused;
import io.claimbuoy.ledger.domain.posting.ByHand.SecondPersonNeeded;
import io.claimbuoy.ledger.domain.posting.ByHand.Taken;
import io.claimbuoy.ledger.domain.posting.ByHand.Typed;
import io.claimbuoy.ledger.domain.posting.OurClaim;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import io.claimbuoy.ledger.domain.posting.PostingPolicy;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Booked;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Outcome;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Parked;
import io.claimbuoy.ledger.domain.posting.Reason;
import io.claimbuoy.ledger.domain.posting.RoleMap;
import io.claimbuoy.ledger.domain.posting.WayOut;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditNote;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

public class PostingExceptions {

  public static final Duration PATIENCE = Duration.ofHours(1);
  private static final int MOST_AT_ONCE = 100;
  private static final int MOST_LINES = 999;
  private static final int MOST_CANDIDATES = 20;
  private static final int SHORTEST_NOTE = 10;
  private static final int LONGEST_NOTE = 500;
  private static final int LONGEST_NUMBER = 20;
  private static final long MOST_CENTS = 9_999_999_999L;
  private static final String CANCELLED = "CANCELLED";
  private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
  private static final Set<WayOut> NEED_A_NOTE =
      EnumSet.of(WayOut.POST_BY_HAND, WayOut.ACCEPT_TAKEBACK, WayOut.DISMISS);

  public record Listed(List<Group> groups, Page<Row> page) {
    public Listed {
      groups = List.copyOf(groups);
    }
  }

  public record Shown(Known known, OurClaim claim, List<Typed> figures, Set<WayOut> ways) {
    public Shown {
      figures = List.copyOf(figures);
      ways = Set.copyOf(ways);
    }
  }

  public record LineChoice(UUID line, Integer fileLine, Typed typed) {}

  public record OriginalChoice(
      UUID id, String trace, LocalDate paidOn, long paidCents, boolean isParked) {}

  public record Ask(WayOut way, UUID claim, UUID original, List<LineChoice> lines, String note) {
    public Ask {
      lines = List.copyOf(lines);
    }
  }

  static final class SecondPersonMissing extends ErrorResponseException {

    private static final long serialVersionUID = 1L;

    private final long cents;

    SecondPersonMissing(long cents) {
      super(
          HttpStatus.UNPROCESSABLE_CONTENT,
          Problems.of(
              HttpStatus.UNPROCESSABLE_CONTENT,
              "second-person-needed",
              "This gives up more than the file of the payer does. A second person has to agree."),
          null);
      this.cents = cents;
    }

    long cents() {
      return cents;
    }
  }

  private record Work(
      Known known, PaidClaim paid, OurClaim claim, Outcome outcome, Map<Integer, UUID> lines) {}

  private final ExceptionStore exceptions;
  private final PostingStore postings;
  private final Journal journal;
  private final Reversals reversals;
  private final Audit audit;

  public PostingExceptions(
      ExceptionStore exceptions,
      PostingStore postings,
      Journal journal,
      Reversals reversals,
      Audit audit) {
    this.exceptions = exceptions;
    this.postings = postings;
    this.journal = journal;
    this.reversals = reversals;
    this.audit = audit;
  }

  @Audited(AuditAction.POSTING_VIEWED)
  @Transactional(readOnly = true)
  public Listed page(Wanted wanted, Integer limit, String cursor) {
    int size = Page.size(limit);
    List<Row> found = exceptions.page(wanted, place(cursor), size + 1);
    audit
        .note(AuditSubject.PRACTICE, wanted.practice(), wanted.practice())
        .with(AuditField.COUNT, Math.min(found.size(), size));
    return new Listed(
        exceptions.groups(wanted.practice()),
        Page.of(found, size, one -> one.createdAt() + " " + one.id()));
  }

  @Audited(AuditAction.POSTING_VIEWED)
  @Transactional(readOnly = true)
  public Shown view(UUID id) {
    Known known = exceptions.find(id).orElseThrow(Problems::notFound);
    noted(known);
    if (known.claim() == null) {
      return new Shown(known, null, List.of(), Set.of());
    }
    OurClaim claim = claims(List.of(known)).get(key(known));
    PaidClaim paid = pointed(known.claim().claim(), claim, known.lines());
    return new Shown(
        known,
        claim,
        claim == null
            ? List.of()
            : ByHand.figures(paid, claim, postings.roles(known.payment().payer())),
        known.row().isSolved() ? Set.of() : ways(known, claim));
  }

  @Audited(AuditAction.POSTING_VIEWED)
  @Transactional(readOnly = true)
  public List<Candidate> candidates(UUID id, String number) {
    if (number != null) {
      new Faults().search(number.strip(), "#/number", LONGEST_NUMBER).raise();
    }
    Known known = exceptions.find(id).orElseThrow(Problems::notFound);
    noted(known);
    return known.claim() == null
        ? List.of()
        : exceptions.candidates(
            known.payment().practice(),
            known.payment().payer(),
            number == null ? null : number.strip(),
            known.claim().claim().lines().stream()
                .map(PaidLine::chargeCents)
                .collect(Collectors.toSet()),
            MOST_CANDIDATES);
  }

  @Audited(AuditAction.POSTING_VIEWED)
  @Transactional(readOnly = true)
  public List<OriginalChoice> originals(UUID id) {
    Known known = exceptions.find(id).orElseThrow(Problems::notFound);
    noted(known);
    if (known.claim() == null || !known.claim().claim().isReversal()) {
      return List.of();
    }
    return reversals.choices(known.claim().id()).stream()
        .limit(MOST_CANDIDATES)
        .map(
            one ->
                new OriginalChoice(
                    one.original().id(),
                    one.trace(),
                    one.paidOn(),
                    one.file().paidCents(),
                    one.original().isParked()))
        .toList();
  }

  private void noted(Known known) {
    audit
        .note(AuditSubject.POSTING_EXCEPTION, known.row().id(), known.row().practice())
        .with(AuditField.KIND, known.row().reason());
  }

  @Audited(AuditAction.EXCEPTION_SOLVED)
  @Transactional
  public void solve(UUID id, Ask ask) {
    solve(id, ask, null);
  }

  void solve(UUID id, Ask ask, Long agreedCents) {
    check(ask);
    Known known = exceptions.hold(id).orElseThrow(Problems::notFound);
    if (known.row().isSolved()) {
      throw alreadySolved();
    }
    if (known.claim() == null) {
      throw notOffered();
    }
    refuseWhileUnposting(known.payment().id());
    Known asked =
        ask.way() == WayOut.CHOOSE_CLAIM
            ? new Known(known.row(), known.payment(), known.claim(), ask.claim(), Map.of())
            : known;
    reversals.hold(
        known.payment(),
        known.claim().claim().isReversal() ? List.of(known.claim().id()) : List.of(),
        Set.of(known.claim().claim().pcn()),
        Stream.ofNullable(asked.chosenClaim()).collect(Collectors.toSet()));
    OurClaim claim = claims(List.of(asked)).get(key(asked));
    if (claim != null && postings.isLeaving(claim.id())) {
      throw unposting("Another payment of this claim is being unposted. Try again in a moment.");
    }
    if (!ways(known, ask.way() == WayOut.CHOOSE_CLAIM ? null : claim).contains(ask.way())) {
      throw notOffered();
    }
    RoleMap roles = postings.roles(known.payment().payer());
    var note =
        audit
            .note(AuditSubject.POSTING_EXCEPTION, id, known.row().practice())
            .with(AuditField.KIND, known.row().reason())
            .with(AuditField.OPERATION, ask.way())
            .with(AuditField.REASON, ask.note() == null ? null : "given");
    if (ask.way() == WayOut.DISMISS) {
      dismiss(known, ask.note());
      note.with(AuditField.STATUS, ask.way().solution());
      return;
    }
    if (ask.way() == WayOut.ACCEPT_TAKEBACK) {
      acceptTakeback(known, ask.note(), agreedCents);
      note.with(AuditField.STATUS, ask.way().solution());
      return;
    }
    if (known.claim().claim().isReversal()) {
      note.with(AuditField.STATUS, takeBack(known, roles, ask, agreedCents, note));
      return;
    }
    Work work = work(asked, claim, roles, ask, agreedCents);
    List<Typed> typed = List.of();
    List<Typed> figures = List.of();
    if (ask.way() == WayOut.POST_BY_HAND) {
      typed = ask.lines().stream().map(LineChoice::typed).toList();
      figures = ByHand.figures(work.paid(), claim, roles);
      note.with(AuditField.AMOUNTS, amounts(claim, typed))
          .with(AuditField.AMOUNTS_OF_FILE, amounts(claim, figures));
    }
    settle(known.payment(), List.of(work), ask.way(), ask.note(), typed, figures);
    note.with(
        AuditField.STATUS,
        work.outcome() instanceof Parked parked ? parked.reason() : ask.way().solution());
  }

  private String takeBack(Known known, RoleMap roles, Ask ask, Long agreedCents, AuditNote note) {
    if (ask.way() == WayOut.POST_BY_HAND) {
      takeBackByHand(known, roles, ask, agreedCents, note);
      return ask.way().solution();
    }
    if (ask.way() == WayOut.CHOOSE_ORIGINAL) {
      new Faults()
          .unless(
              reversals.choices(known.claim().id()).stream()
                  .anyMatch(one -> one.original().id().equals(ask.original())),
              "#/originalId",
              "Choose one of the payments that this could take back.")
          .raise();
    }
    return settle(
            known.payment(),
            List.of(known),
            reversals.take(
                known.payment(),
                List.of(known.claim()),
                Account.UNAPPLIED_INSURANCE,
                ask.original()),
            ask.way(),
            ask.note())
        .getFirst();
  }

  private void takeBackByHand(
      Known known, RoleMap roles, Ask ask, Long agreedCents, AuditNote note) {
    List<Typed> typed = ask.lines().stream().map(LineChoice::typed).toList();
    PaidClaim file = known.claim().claim();
    List<Typed> figures = new ArrayList<>();
    Ended done =
        reversals
            .byHand(
                known.payment(),
                known.claim(),
                () -> {
                  OurClaim claim = claims(List.of(known)).get(key(known));
                  PaidClaim paid = pointed(file, claim, known.lines());
                  Booked booked =
                      byHand(paid, claim, roles, ask.lines(), known.payment().id(), agreedCents);
                  figures.addAll(ByHand.figures(paid, claim, roles));
                  note.with(AuditField.AMOUNTS, amounts(claim, typed))
                      .with(AuditField.AMOUNTS_OF_FILE, amounts(claim, figures));
                  return booked.lines();
                })
            .orElseThrow(
                () ->
                    Problems.refusal(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "original-missing",
                        "There is no posting of this claim that could be taken back."));
    exceptions.solve(
        known.payment().id(),
        List.of(new Solved(known.row().id(), ask.way().solution(), ask.note(), typed, figures)),
        List.of(done.result()));
  }

  private List<String> settle(
      Payment payment,
      List<Known> rows,
      List<Reversals.Outcome> outcomes,
      WayOut way,
      String note) {
    List<StillOpen> open = new ArrayList<>();
    List<Solved> solved = new ArrayList<>();
    List<Result> results = new ArrayList<>();
    List<String> told = new ArrayList<>();
    for (int at = 0; at < rows.size(); at++) {
      Known row = rows.get(at);
      switch (outcomes.get(at)) {
        case Left left -> {
          open.add(
              new StillOpen(
                  row.row().id(),
                  left.posting(),
                  left.reason(),
                  List.of(),
                  left.claim(),
                  row.lines()));
          told.add(left.reason().name());
        }
        case Ended done -> {
          String solution =
              done.result().state() == ClaimState.CANCELLED ? CANCELLED : way.solution();
          solved.add(new Solved(row.row().id(), solution, note, List.of(), List.of()));
          results.add(done.result());
          told.add(solution);
        }
      }
    }
    if (!open.isEmpty()) {
      exceptions.keepOpen(open);
    }
    if (!solved.isEmpty()) {
      exceptions.solve(payment.id(), solved, results);
    }
    return told;
  }

  private static void check(Ask ask) {
    Faults faults = new Faults().unless(ask.way() != null, "#/action", "Choose what to do.");
    if (ask.note() != null || NEED_A_NOTE.contains(ask.way())) {
      faults
          .text(
              ask.note(),
              "#/note",
              NEED_A_NOTE.contains(ask.way()) ? SHORTEST_NOTE : 1,
              LONGEST_NOTE)
          .unless(
              ask.note() == null || !CONTROL.matcher(ask.note()).find(),
              "#/note",
              "Write one line of text.");
    }
    if (ask.way() == WayOut.CHOOSE_CLAIM) {
      faults.unless(ask.claim() != null, "#/claimId", "Choose the claim.");
    }
    if (ask.way() == WayOut.CHOOSE_ORIGINAL) {
      faults.unless(ask.original() != null, "#/originalId", "Choose the payment.");
    }
    if (ask.way() == WayOut.CHOOSE_LINES || ask.way() == WayOut.POST_BY_HAND) {
      faults.list(ask.lines(), "#/lines", 1, MOST_LINES);
    }
    for (int at = 0; at < ask.lines().size(); at++) {
      LineChoice line = ask.lines().get(at);
      faults
          .unless(line.line() != null, "#/lines/" + at + "/claimLineId", "Choose the line.")
          .unless(
              Stream.of(
                      line.typed().paidCents(),
                      line.typed().contractCents(),
                      line.typed().governmentCents(),
                      line.typed().patientCents())
                  .allMatch(cents -> cents >= -MOST_CENTS && cents <= MOST_CENTS),
              "#/lines/" + at + "/paidCents",
              "An amount is too large.");
    }
    faults.raise();
  }

  private static List<String> amounts(OurClaim claim, List<Typed> typed) {
    Map<UUID, Integer> numbers =
        claim.lines().stream().collect(Collectors.toMap(OurLine::id, OurLine::no));
    return typed.stream()
        .map(
            one ->
                "line %d: paid %d, contract %d, government %d, patient %d"
                    .formatted(
                        numbers.get(one.line()),
                        one.paidCents(),
                        one.contractCents(),
                        one.governmentCents(),
                        one.patientCents()))
        .toList();
  }

  private Work work(Known known, OurClaim claim, RoleMap roles, Ask ask, Long agreedCents) {
    PaidClaim file = known.claim().claim();
    UUID remittance = known.payment().id();
    return switch (ask.way()) {
      case CHOOSE_CLAIM -> {
        new Faults()
            .unless(
                claim != null,
                "#/claimId",
                "This is no claim of this practice to this payer with its charge in the ledger.")
            .raise();
        yield decided(known, claim, roles, Map.of());
      }
      case CHOOSE_LINES -> decided(known, claim, roles, choices(file, claim, ask.lines()));
      case ACCEPT_OVERPAYMENT -> {
        Work again = decided(known, claim, roles, known.lines());
        if (!(again.outcome() instanceof Parked parked)
            || !WayOut.of(parked.reason(), file.paidCents(), file.isReversal(), true)
                .contains(WayOut.ACCEPT_OVERPAYMENT)) {
          throw Problems.refusal(
              HttpStatus.CONFLICT,
              "exception-changed",
              "This is no overpayment any more. Try the claim again instead.");
        }
        yield new Work(
            known,
            again.paid(),
            claim,
            PostingPolicy.onlyPaid(again.paid(), claim, roles, remittance),
            known.lines());
      }
      case POST_BY_HAND -> {
        PaidClaim paid = pointed(file, claim, known.lines());
        yield new Work(
            known,
            paid,
            claim,
            byHand(paid, claim, roles, ask.lines(), remittance, agreedCents),
            known.lines());
      }
      default -> decided(known, claim, roles, known.lines());
    };
  }

  private static Booked byHand(
      PaidClaim paid,
      OurClaim claim,
      RoleMap roles,
      List<LineChoice> lines,
      UUID remittance,
      Long agreedCents) {
    List<Typed> typed = lines.stream().map(LineChoice::typed).toList();
    return switch (ByHand.check(paid, claim, roles, typed, remittance)) {
      case Taken taken -> taken.booked();
      case Refused refused ->
          throw Problems.faults(
              "fields-invalid",
              "Some fields are not right.",
              refused.faults().stream().map(PostingExceptions::fault).toList());
      case SecondPersonNeeded needed -> {
        agreed(needed.cents(), agreedCents);
        yield needed.booked();
      }
    };
  }

  private static Problems.Fault fault(Fault one) {
    return new Problems.Fault(
        "#/lines/" + one.at() + "/" + one.part(),
        switch (one.wrong()) {
          case NO_SUCH_LINE -> "This line does not belong to the claim.";
          case LINE_TWICE -> "This line is there twice.";
          case OTHER_SIGN -> "Every part has the sign of the payment.";
          case MORE_THAN_OPEN -> "This is more than what is open on the line.";
          case MORE_THAN_CHARGED -> "More than the charge would be open on the line.";
          case PAID_DIFFERS -> "The paid parts do not add up to the payment of the file.";
        });
  }

  private static Map<Integer, UUID> choices(
      PaidClaim file, OurClaim claim, List<LineChoice> lines) {
    Set<UUID> ours = claim.lines().stream().map(OurLine::id).collect(Collectors.toSet());
    Faults faults = new Faults();
    Map<Integer, UUID> chosen = new HashMap<>();
    for (int at = 0; at < lines.size(); at++) {
      LineChoice one = lines.get(at);
      String place = "#/lines/" + at + "/";
      faults
          .unless(
              one.fileLine() != null
                  && one.fileLine() >= 1
                  && one.fileLine() <= file.lines().size()
                  && !chosen.containsKey(one.fileLine()),
              place + "fileLine",
              "Name each line of the file once.")
          .unless(
              ours.contains(one.line()) && !chosen.containsValue(one.line()),
              place + "claimLineId",
              "Choose a line of this claim, and each only once.");
      if (one.fileLine() != null) {
        chosen.put(one.fileLine(), one.line());
      }
    }
    faults
        .unless(chosen.size() == file.lines().size(), "#/lines", "Choose a line for each line.")
        .raise();
    return chosen;
  }

  private static void agreed(long cents, Long agreedCents) {
    if (agreedCents == null || agreedCents != cents) {
      throw new SecondPersonMissing(cents);
    }
  }

  private void refuseWhileUnposting(UUID remittance) {
    if (postings.find(remittance).orElseThrow().state().isLeaving()) {
      throw unposting("The whole payment is being unposted.");
    }
  }

  static ErrorResponseException alreadySolved() {
    return Problems.refusal(
        HttpStatus.CONFLICT, "exception-solved", "Somebody has solved this already.");
  }

  private static ErrorResponseException unposting(String detail) {
    return Problems.refusal(HttpStatus.CONFLICT, "file-unposting", detail);
  }

  private void acceptTakeback(Known known, String note, Long agreedCents) {
    Payment payment = known.payment();
    long taken = Math.negateExact(known.claim().claim().paidCents());
    agreed(taken, agreedCents);
    Dimensions about = new Dimensions(null, null, null, payment.payer(), null, payment.id(), null);
    journal.post(
        List.of(
            new JournalEntry(
                payment.practice(),
                EntryKind.TAKEBACK_ACCEPTED,
                payment.day(),
                new Source(SourceType.CLAIM_POSTING, known.claim().id(), known.claim().attempt()),
                null,
                note,
                List.of(
                    new JournalLine(Account.PROVIDER_LEVEL, taken, about),
                    new JournalLine(Account.UNAPPLIED_INSURANCE, -taken, about)))));
    exceptions.solve(
        payment.id(),
        List.of(
            new Solved(
                known.row().id(), WayOut.ACCEPT_TAKEBACK.solution(), note, List.of(), List.of())),
        List.of());
  }

  private void dismiss(Known known, String note) {
    exceptions.solve(
        known.payment().id(),
        List.of(
            new Solved(known.row().id(), WayOut.DISMISS.solution(), note, List.of(), List.of())),
        List.of());
  }

  @Transactional(readOnly = true)
  public List<UUID> foundLater() {
    return exceptions.foundLater(PATIENCE, MOST_AT_ONCE);
  }

  @NotAudited(because = "Nobody asked for it. The journal and the row keep what was booked.")
  @Transactional
  public void retry(UUID remittance) {
    List<Known> rows = exceptions.holdFoundLater(remittance, PATIENCE, MOST_AT_ONCE);
    if (rows.isEmpty() || postings.find(remittance).orElseThrow().state().isLeaving()) {
      return;
    }
    Payment payment = rows.getFirst().payment();
    List<Known> back = rows.stream().filter(row -> row.claim().claim().isReversal()).toList();
    reversals.hold(
        payment,
        back.stream().map(row -> row.claim().id()).toList(),
        rows.stream().map(row -> row.claim().claim().pcn()).collect(Collectors.toSet()),
        Set.of());
    if (!back.isEmpty()) {
      settle(
          payment,
          back,
          reversals.take(
              payment, back.stream().map(Known::claim).toList(), Account.UNAPPLIED_INSURANCE, null),
          WayOut.RETRY,
          null);
    }
    List<Known> decisions = rows.stream().filter(row -> !row.claim().claim().isReversal()).toList();
    if (!decisions.isEmpty()) {
      decide(payment, decisions);
    }
  }

  @NotAudited(because = "Nobody asked for it. The journal and the row keep what was booked.")
  @Transactional
  public Optional<UUID> correct(UUID remittance, UUID after) {
    List<Known> rows = exceptions.holdReplaced(remittance, after, MOST_AT_ONCE);
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    Payment payment = rows.getFirst().payment();
    reversals.hold(
        payment,
        List.of(),
        rows.stream().map(row -> row.claim().claim().pcn()).collect(Collectors.toSet()),
        Set.of());
    decide(payment, rows);
    return Optional.of(rows.getLast().row().id());
  }

  private void decide(Payment payment, List<Known> rows) {
    Map<UUID, OurClaim> current = new HashMap<>();
    Map<String, OurClaim> known = claims(rows);
    known.values().forEach(claim -> current.put(claim.id(), claim));
    RoleMap roles = postings.roles(payment.payer());
    List<Work> works = new ArrayList<>();
    for (Known row : rows) {
      OurClaim first = known.get(key(row));
      OurClaim claim = first == null ? null : current.get(first.id());
      Work work = decided(row, claim, roles, row.lines());
      if (work.outcome() instanceof Booked booked) {
        current.put(claim.id(), claim.after(booked.decisions()));
      }
      works.add(work);
    }
    settle(payment, works, WayOut.RETRY, null, List.of(), List.of());
  }

  private static Work decided(
      Known known, OurClaim claim, RoleMap roles, Map<Integer, UUID> lines) {
    PaidClaim paid = pointed(known.claim().claim(), claim, lines);
    Outcome outcome;
    try {
      outcome =
          PostingPolicy.decide(
              paid, claim, roles, Account.UNAPPLIED_INSURANCE, known.payment().id());
    } catch (ArithmeticException tooLarge) {
      outcome = new Parked(Reason.HELD_BY_CHECK, List.of("FAILED"));
    }
    return new Work(known, paid, claim, outcome, lines);
  }

  private void settle(
      Payment payment,
      List<Work> works,
      WayOut way,
      String note,
      List<Typed> typed,
      List<Typed> figures) {
    List<Work> solved = works.stream().filter(work -> work.outcome() instanceof Booked).toList();
    List<StillOpen> open = new ArrayList<>();
    for (Work work : works) {
      if (work.outcome() instanceof Parked parked) {
        open.add(
            new StillOpen(
                work.known().row().id(),
                work.known().claim().id(),
                parked.reason(),
                parked.codes(),
                work.claim() == null ? null : work.claim().id(),
                work.lines()));
      }
    }
    if (!open.isEmpty()) {
      exceptions.keepOpen(open);
    }
    if (solved.isEmpty()) {
      return;
    }
    Map<UUID, Booking> before = bookedBefore(solved);
    Map<UUID, UUID> entries = post(payment, solved);
    exceptions.solve(
        payment.id(),
        solved.stream()
            .map(work -> new Solved(work.known().row().id(), way.solution(), note, typed, figures))
            .toList(),
        solved.stream().map(work -> result(work, entries.get(work.known().claim().id()))).toList());
    reversals.tell(payment, solved.stream().map(work -> decision(work, before)).toList());
  }

  private Map<UUID, Booking> bookedBefore(List<Work> solved) {
    Set<UUID> decidedBefore =
        solved.stream()
            .filter(work -> booked(work).decisions().stream().anyMatch(one -> one.line().decided()))
            .map(work -> work.claim().id())
            .collect(Collectors.toSet());
    return decidedBefore.isEmpty() ? Map.of() : exceptions.booked(decidedBefore);
  }

  private Map<UUID, UUID> post(Payment payment, List<Work> solved) {
    List<Work> moving = solved.stream().filter(work -> !booked(work).lines().isEmpty()).toList();
    List<JournalStore.Posted> posted =
        journal.post(
            moving.stream()
                .map(
                    work ->
                        new JournalEntry(
                            payment.practice(),
                            EntryKind.REMITTANCE_REMAINDER,
                            payment.day(),
                            new Source(
                                SourceType.CLAIM_POSTING,
                                work.known().claim().id(),
                                work.known().claim().attempt()),
                            null,
                            null,
                            booked(work).lines()))
                .toList());
    return IntStream.range(0, moving.size())
        .boxed()
        .collect(
            Collectors.toMap(at -> moving.get(at).known().claim().id(), at -> posted.get(at).id()));
  }

  private static Booked booked(Work work) {
    return (Booked) work.outcome();
  }

  private static Result result(Work work, UUID entry) {
    boolean moved = entry != null || work.paid().paidCents() != 0;
    return new Result(
        work.known().claim().id(),
        moved ? ClaimState.POSTED : ClaimState.NO_MONEY,
        work.claim().id(),
        entry,
        booked(work).decisions().stream().map(one -> one.line().chargeLine()).toList(),
        booked(work).decisions().stream()
            .filter(one -> !one.line().decided())
            .map(one -> one.line().chargeLine())
            .toList());
  }

  private static Decision decision(Work work, Map<UUID, Booking> before) {
    OurClaim after = work.claim().after(booked(work).decisions());
    return Decision.of(
        work.known().claim().id(),
        work.paid(),
        after,
        after.openCents(),
        booked(work).decisions().stream()
            .map(one -> together(one, before.get(one.line().chargeLine())))
            .toList());
  }

  private static Decided together(Decided now, Booking before) {
    return before == null
        ? now
        : new Decided(
            now.line(),
            now.paidCents() + before.paidCents(),
            now.contractCents() + before.contractCents(),
            now.governmentCents() + before.governmentCents(),
            now.patientCents() + before.patientCents(),
            now.deniedCents(),
            now.deniedCodes(),
            now.adjustments());
  }

  private Map<String, OurClaim> claims(Collection<Known> rows) {
    Payment payment = rows.iterator().next().payment();
    Map<String, OurClaim> found =
        postings.claims(
            payment.practice(),
            rows.stream().map(row -> row.claim().claim().pcn()).collect(Collectors.toSet()),
            rows.stream().map(Known::chosenClaim).filter(Objects::nonNull).toList());
    return found.entrySet().stream()
        .filter(one -> one.getValue().payer().equals(payment.payer()))
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  private static String key(Known known) {
    return known.chosenClaim() == null
        ? known.claim().claim().pcn()
        : known.chosenClaim().toString();
  }

  private Set<WayOut> ways(Known known, OurClaim claim) {
    PaidClaim file = known.claim().claim();
    Set<WayOut> ways =
        WayOut.of(known.row().reason(), file.paidCents(), file.isReversal(), claim != null);
    if (known.row().reason() == Reason.HELD_BY_CHECK
        && ways.contains(WayOut.ACCEPT_TAKEBACK)
        && !reversals.choices(known.claim().id()).isEmpty()) {
      ways.remove(WayOut.ACCEPT_TAKEBACK);
    }
    return ways;
  }

  private static ErrorResponseException notOffered() {
    return Problems.refusal(
        HttpStatus.UNPROCESSABLE_CONTENT,
        "action-not-offered",
        "This cannot be solved in this way. Look at it again.");
  }

  static PaidClaim pointed(PaidClaim paid, OurClaim claim, Map<Integer, UUID> lines) {
    if (claim == null || lines.isEmpty()) {
      return paid;
    }
    Map<UUID, OurLine> ours =
        claim.lines().stream().collect(Collectors.toMap(OurLine::id, Function.identity()));
    return paid.pointingAt(
        lines.entrySet().stream()
            .filter(one -> ours.containsKey(one.getValue()))
            .collect(
                Collectors.toMap(Map.Entry::getKey, one -> ours.get(one.getValue()).reference())));
  }

  private static Place place(String cursor) {
    String after = Page.after(cursor);
    if (after.isEmpty()) {
      return null;
    }
    String[] parts = after.split(" ", 2);
    try {
      return new Place(Instant.parse(parts[0]), UUID.fromString(parts[parts.length - 1]));
    } catch (DateTimeException | IllegalArgumentException wrong) {
      throw Page.wrongCursor();
    }
  }
}
