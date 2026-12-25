package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.PriorAuthStore.Entered;
import io.claimbuoy.billing.application.PriorAuthStore.Filter;
import io.claimbuoy.billing.application.PriorAuthStore.Place;
import io.claimbuoy.billing.application.PriorAuthStore.Said;
import io.claimbuoy.billing.application.PriorAuthStore.Shown;
import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.PayerRule;
import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.billing.domain.PriorAuth;
import io.claimbuoy.billing.domain.PriorAuth.Answer;
import io.claimbuoy.billing.domain.PriorAuth.Asked;
import io.claimbuoy.billing.domain.PriorAuth.Granted;
import io.claimbuoy.billing.domain.PriorAuth.Route;
import io.claimbuoy.billing.domain.PriorAuth.State;
import io.claimbuoy.billing.domain.Provider;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditNote;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

public class PriorAuths {

  public record Request(
      UUID coverage, UUID provider, PriorAuth.Urgency urgency, List<WantedLine> lines) {}

  public record WantedLine(String code, Integer units, LocalDate first, LocalDate last) {}

  public record GivenLine(String code, Integer units, LocalDate first, LocalDate last) {}

  public record Decision(State state, String number, String reasonCode, List<GivenLine> lines) {}

  public record Detail(Shown shown, List<Said> answers) {}

  public record Question(
      PriorAuth auth,
      Coverage coverage,
      Patient patient,
      Payer payer,
      Practice practice,
      Provider provider) {}

  static final Duration BETWEEN_ROUNDS = Duration.ofHours(6);
  static final int MOST_ROUNDS = 60;

  private static final Duration BETWEEN_CLICKS = Duration.ofMinutes(1);
  private static final int AT_ONCE = 500;
  private static final int MOST_LINES = 20;
  private static final int MOST_UNITS = 999;
  private static final int MOST_GIVEN_UNITS = 99_999;
  private static final Pattern CODE = Pattern.compile("[A-Z0-9.-]{1,20}");
  private static final Pattern NUMBER = Pattern.compile("[\\x21-\\x7E]{1,50}");
  private static final Pattern REASON = Pattern.compile("[A-Z0-9]{1,30}");
  private static final Pattern KEY = Pattern.compile("-?[0-9]{1,12}(\\.[0-9]{1,9})?");
  private static final Set<State> DECIDED = Set.of(State.APPROVED, State.PARTIAL, State.DENIED);

  private final PriorAuthStore store;
  private final PatientStore patients;
  private final PayerStore payers;
  private final PracticeStore practices;
  private final ProviderStore providers;
  private final Codes codes;
  private final AuthorizationDesk desk;
  private final AuthorizationMetrics metrics;
  private final Audit audit;
  private final Clock clock;
  private final TransactionTemplate transaction;

  public PriorAuths(
      PriorAuthStore store,
      PatientStore patients,
      PayerStore payers,
      PracticeStore practices,
      ProviderStore providers,
      Codes codes,
      AuthorizationDesk desk,
      AuthorizationMetrics metrics,
      Audit audit,
      Clock clock,
      TransactionTemplate transaction) {
    this.store = store;
    this.patients = patients;
    this.payers = payers;
    this.practices = practices;
    this.providers = providers;
    this.codes = codes;
    this.desk = desk;
    this.metrics = metrics;
    this.audit = audit;
    this.clock = clock;
    this.transaction = transaction;
  }

  @Audited(AuditAction.AUTHORIZATION_ADDED)
  @Transactional
  public PriorAuth add(Request wanted) {
    Coverage coverage =
        wanted.coverage() == null ? null : patients.coverage(wanted.coverage()).orElse(null);
    Provider provider =
        wanted.provider() == null ? null : providers.find(wanted.provider()).orElse(null);
    Faults faults =
        new Faults()
            .unless(
                coverage != null && coverage.status() == Patient.Status.ACTIVE,
                "#/coverageId",
                "Choose a coverage of the patient.")
            .unless(
                provider != null
                    && provider.status() == Provider.Status.ACTIVE
                    && (coverage == null || provider.practiceId().equals(coverage.practiceId())),
                "#/providerId",
                "Choose a provider of this practice.")
            .unless(wanted.urgency() != null, "#/urgency", "Choose how urgent it is.")
            .list(wanted.lines(), "#/lines", 1, MOST_LINES);
    faults.raise();
    checkLines(faults, wanted.lines(), coverage);
    faults.raise();
    PriorAuth added =
        store.add(
            coverage,
            provider.id(),
            wanted.urgency(),
            rule(coverage, today(coverage.practiceId()))
                .map(PriorAuths::routeOf)
                .orElse(Route.MANUAL),
            wanted.lines().stream()
                .map(line -> new Asked(line.code(), line.units(), days(line)))
                .toList());
    note(added)
        .with(AuditField.PATIENT, added.patientId())
        .with(AuditField.COVERAGE, coverage.id())
        .with(AuditField.CODE, codes(added));
    return added;
  }

  private void checkLines(Faults faults, List<WantedLine> lines, Coverage coverage) {
    Set<String> known = knownCodes(lines);
    Set<String> seen = new HashSet<>();
    for (int at = 0; at < lines.size(); at++) {
      WantedLine line = lines.get(at);
      String pointer = "#/lines/" + at;
      faults
          .unless(
              line.code() != null && known.contains(line.code()),
              pointer + "/code",
              "Choose a code from the list.")
          .unless(
              line.code() == null || seen.add(line.code()),
              pointer + "/code",
              "This code is on another line. Add its units there.")
          .unless(
              line.units() != null && line.units() >= 1 && line.units() <= MOST_UNITS,
              pointer + "/units",
              "Write a number from 1 to 999.")
          .unless(line.last() != null, pointer + "/lastDay", "Choose the last day.")
          .days(line.first(), line.last(), pointer);
      if (isInOrder(line)) {
        faults
            .unless(
                coverage.covers(line.first()),
                pointer + "/firstDay",
                "The coverage is not valid on this day.")
            .unless(
                line.last().isBefore(line.first().plusYears(1)),
                pointer + "/lastDay",
                "Ask for one year at most.");
      }
    }
  }

  private static boolean isInOrder(WantedLine line) {
    return line.last() != null && Days.areInOrder(line.first(), line.last());
  }

  private static Days days(WantedLine line) {
    return new Days(line.first(), line.last());
  }

  private Set<String> knownCodes(List<WantedLine> lines) {
    Map<String, LocalDate> asked =
        lines.stream()
            .filter(PriorAuths::isInOrder)
            .filter(line -> line.code() != null && CODE.matcher(line.code()).matches())
            .collect(
                Collectors.toMap(WantedLine::code, WantedLine::first, (first, second) -> first));
    return asked.isEmpty() ? Set.of() : codes.known(CodeSet.Kind.PROCEDURE, asked);
  }

  @Audited(AuditAction.AUTHORIZATION_SENT)
  @Transactional
  public PriorAuth send(UUID id) {
    PriorAuth known = found(id);
    Instant now = clock.instant();
    PriorAuth sent =
        known.state() == State.DRAFT
            ? sendFirst(known, now)
            : store
                .askAgain(id, now.minus(BETWEEN_CLICKS), MOST_ROUNDS, now)
                .orElseThrow(() -> notNow(known));
    desk.ask(List.of(sent), true);
    note(sent).with(AuditField.STATUS, sent.state()).with(AuditField.COUNT, sent.round() + 1);
    return sent;
  }

  private PriorAuth sendFirst(PriorAuth known, Instant now) {
    Coverage coverage = patients.coverage(known.coverageId()).orElseThrow();
    if (coverage.status() != Patient.Status.ACTIVE) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "coverage-inactive",
          "This coverage was entered by mistake. Write a new request for another one.");
    }
    PayerRule rule =
        rule(coverage, today(known.practiceId()))
            .filter(one -> routeOf(one) != Route.MANUAL)
            .orElseThrow(
                () ->
                    Problems.refusal(
                        HttpStatus.CONFLICT,
                        "payer-takes-no-requests",
                        "This payer takes no requests from here. Ask by phone or on its page, then"
                            + " record the answer."));
    PayerRule.Authorizations terms = rule.terms().authorizations();
    PriorAuth sent =
        store
            .send(
                known.id(),
                routeOf(rule),
                now,
                known.urgency().due(now, terms.urgentHours(), terms.standardDays()))
            .orElseThrow(() -> notNow(known));
    metrics.count(List.of(new Entered(sent.route(), State.SENT)));
    return sent;
  }

  private static RuntimeException notNow(PriorAuth known) {
    boolean waits = known.state() == State.SENT || known.state() == State.PENDED;
    if (waits && known.route() != Route.MANUAL && known.round() < MOST_ROUNDS) {
      return Problems.refusal(
          HttpStatus.CONFLICT,
          "asked-just-now",
          "The payer was asked a moment ago. Wait a minute.");
    }
    return Problems.refusal(
        HttpStatus.CONFLICT, "not-open", "This request cannot be sent. Load the page again.");
  }

  @Audited(AuditAction.AUTHORIZATION_RECORDED)
  @Transactional
  public PriorAuth record(UUID id, String ifMatch, Decision said) {
    PriorAuth known = found(id);
    EntityTags.require(ifMatch, known.version());
    checkDecision(said, known);
    Instant now = clock.instant();
    if (known.state() == State.DRAFT) {
      store.send(id, Route.MANUAL, now, null).orElseThrow(() -> notNow(known));
    } else if (!known.state().canBecome(said.state())) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "already-decided", "This request has its answer already.");
    }
    boolean granted = said.state() != State.DENIED;
    Answer answer =
        new Answer(
            said.state(),
            granted ? said.number() : null,
            said.reasonCode(),
            null,
            false,
            granted ? given(said) : List.of(),
            null);
    List<Entered> taken = store.answer(Map.of(id, known.settled(answer)), now);
    if (taken.isEmpty()) {
      throw changedMeanwhile();
    }
    metrics.count(taken);
    note(known)
        .with(AuditField.STATUS, said.state())
        .with(AuditField.NUMBER, said.number())
        .with(AuditField.REASON, said.reasonCode());
    return found(id);
  }

  private static List<Granted> given(Decision said) {
    return said.lines().stream()
        .map(
            line ->
                new Granted(
                    line.code(),
                    line.units(),
                    line.units() == 0 ? null : new Days(line.first(), line.last())))
        .toList();
  }

  private static void checkDecision(Decision said, PriorAuth known) {
    boolean granted = said.state() == State.APPROVED || said.state() == State.PARTIAL;
    Faults faults =
        new Faults()
            .unless(
                said.state() != null && DECIDED.contains(said.state()),
                "#/state",
                "Choose what the payer decided.")
            .unless(
                said.number() == null ? !granted : NUMBER.matcher(said.number()).matches(),
                "#/number",
                "Write the number of the payer, up to 50 letters and digits.")
            .unless(
                said.reasonCode() == null || REASON.matcher(said.reasonCode()).matches(),
                "#/reasonCode",
                "Write up to 30 capital letters or digits, or leave it empty.");
    if (granted) {
      faults.list(said.lines(), "#/lines", 1, MOST_LINES);
    }
    faults.raise();
    if (granted) {
      checkGiven(faults, said.lines(), known);
      faults.raise();
    }
  }

  private static void checkGiven(Faults faults, List<GivenLine> lines, PriorAuth known) {
    Set<String> open =
        known.lines().stream().map(line -> line.asked().code()).collect(Collectors.toSet());
    faults.unless(
        lines.size() == open.size(), "#/lines", "Write the answer for each code of the request.");
    for (int at = 0; at < lines.size(); at++) {
      GivenLine line = lines.get(at);
      String pointer = "#/lines/" + at;
      faults
          .unless(
              line.code() != null && open.remove(line.code()),
              pointer + "/code",
              "This code is not on the request, or it is here twice.")
          .unless(
              line.units() != null && line.units() >= 0 && line.units() <= MOST_GIVEN_UNITS,
              pointer + "/units",
              "Write a number from 0 to 99999.");
      if (line.units() == null || line.units() > 0) {
        faults
            .days(line.first(), line.last(), pointer)
            .unless(line.last() != null, pointer + "/lastDay", "Choose the last day.");
      }
    }
    faults.unless(
        lines.stream().anyMatch(line -> line.units() != null && line.units() > 0),
        "#/lines",
        "At least one code has units. Choose Denied when the payer gave none.");
  }

  @Audited(AuditAction.AUTHORIZATION_CANCELLED)
  @Transactional
  public PriorAuth cancel(UUID id, String ifMatch) {
    PriorAuth known = found(id);
    EntityTags.require(ifMatch, known.version());
    if (!known.state().canBecome(State.CANCELLED)) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "not-approved", "Only an approved authorization can be cancelled.");
    }
    if (!store.cancel(id, known.version(), clock.instant())) {
      throw changedMeanwhile();
    }
    metrics.count(List.of(new Entered(known.route(), State.CANCELLED)));
    note(known).with(AuditField.STATUS, State.CANCELLED);
    return found(id);
  }

  private static RuntimeException changedMeanwhile() {
    return Problems.refusal(
        HttpStatus.CONFLICT, "changed-meanwhile", "Somebody changed it. Load the page again.");
  }

  @Audited(AuditAction.AUTHORIZATION_VIEWED)
  @Transactional(readOnly = true)
  public Detail view(UUID id) {
    Shown shown = store.shown(id).orElseThrow(Problems::notFound);
    note(shown.auth());
    return new Detail(shown, store.answers(id));
  }

  @Audited(AuditAction.AUTHORIZATIONS_LISTED)
  @Transactional(readOnly = true)
  public Page<Shown> page(Filter filter, Integer limit, String cursor) {
    int size = Page.size(limit);
    List<Shown> found = store.page(filter, place(cursor), size + 1, clock.instant());
    audit
        .note(
            filter.patient() == null ? AuditSubject.PRACTICE : AuditSubject.PATIENT,
            filter.patient() == null ? filter.practice() : filter.patient(),
            filter.practice())
        .with(AuditField.FILTERS, filter.tab())
        .with(AuditField.COUNT, Math.min(found.size(), size));
    return Page.of(found, size, one -> one.key().toPlainString() + " " + one.auth().id());
  }

  private static Place place(String cursor) {
    String after = Page.after(cursor);
    if (after.isEmpty()) {
      return null;
    }
    String[] parts = after.split(" ", 2);
    if (parts.length < 2 || !KEY.matcher(parts[0]).matches()) {
      throw Page.wrongCursor();
    }
    try {
      return new Place(new BigDecimal(parts[0]), UUID.fromString(parts[1]));
    } catch (IllegalArgumentException wrong) {
      throw Page.wrongCursor();
    }
  }

  @Audited(AuditAction.AUTHORIZATION_TEXT_READ)
  public List<String> texts(UUID id) {
    PriorAuth known = transaction.execute(status -> found(id));
    note(known);
    try {
      return desk.texts(id);
    } catch (PayerDesk.Silent away) {
      throw Problems.refusal(
          HttpStatus.SERVICE_UNAVAILABLE,
          "answer-unavailable",
          "The text of this answer cannot be read right now. Try again in a moment.");
    }
  }

  @Audited(AuditAction.AUTHORIZATION_VIEWED)
  @Transactional(readOnly = true)
  public AuthNeed need(UUID coverage, String code, LocalDate on, int units) {
    new Faults()
        .matches(code, CODE, "#/code", "Write a code such as ZZ301.")
        .unless(units >= 1 && units <= MOST_UNITS, "#/units", "Write a number from 1 to 999.")
        .raise();
    Coverage known = patients.coverage(coverage).orElseThrow(Problems::notFound);
    audit.note(AuditSubject.COVERAGE, known.id(), known.practiceId()).with(AuditField.CODE, code);
    List<String> masks =
        rule(known, on).map(rule -> rule.terms().authorizations().requiredFor()).orElse(List.of());
    return AuthNeed.of(
        masks, masks.isEmpty() ? List.of() : store.granted(coverage, code), code, on, units);
  }

  @NotAudited(because = "the service that is given has the entry")
  @Transactional
  public boolean reserve(UUID id, String code, int units, LocalDate on) {
    return store.reserve(id, code, counted(units), on);
  }

  @NotAudited(because = "the service that is taken back has the entry")
  @Transactional
  public boolean giveBack(UUID id, String code, int units) {
    return store.giveBack(id, code, counted(units));
  }

  private static int counted(int units) {
    if (units < 1) {
      throw new IllegalArgumentException("at least one unit is taken or given back");
    }
    return units;
  }

  @Transactional(readOnly = true)
  public Question question(UUID id) {
    PriorAuth auth = found(id);
    Coverage coverage = patients.coverage(auth.coverageId()).orElseThrow();
    return new Question(
        auth,
        coverage,
        patients.find(auth.patientId()).orElseThrow(),
        payers.find(coverage.terms().payerId()).orElseThrow(),
        practices.find(auth.practiceId()).orElseThrow(),
        providers.find(auth.providerId()).orElseThrow());
  }

  @NotAudited(because = "the history of the request has each answer")
  @Transactional
  public void answered(Map<UUID, Answer> answers) {
    Map<UUID, Answer> settled =
        store.all(answers.keySet()).stream()
            .collect(
                Collectors.toMap(PriorAuth::id, known -> known.settled(answers.get(known.id()))));
    if (!settled.isEmpty()) {
      metrics.count(store.answer(settled, clock.instant()));
    }
  }

  @NotAudited(because = "the history of the request has each answer")
  @Transactional
  public void followUp() {
    Instant now = clock.instant();
    Instant before = now.minus(BETWEEN_ROUNDS);
    metrics.count(store.giveUp(before, MOST_ROUNDS, AT_ONCE, now));
    metrics.count(store.expire(now));
    desk.ask(store.askSilentOnesAgain(before, MOST_ROUNDS, AT_ONCE, now), false);
    metrics.late(store.late(now));
  }

  private PriorAuth found(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  private LocalDate today(UUID practice) {
    return LocalDate.ofInstant(
        clock.instant(), ZoneId.of(practices.find(practice).orElseThrow().timeZone()));
  }

  private Optional<PayerRule> rule(Coverage coverage, LocalDate day) {
    return payers.rules(coverage.terms().payerId()).stream()
        .filter(rule -> rule.effective().contains(day))
        .findFirst();
  }

  private static Route routeOf(PayerRule rule) {
    return Route.of(rule.terms().authorizations().route());
  }

  private static String codes(PriorAuth auth) {
    return auth.lines().stream().map(line -> line.asked().code()).collect(Collectors.joining(" "));
  }

  private AuditNote note(PriorAuth auth) {
    return audit.note(AuditSubject.PRIOR_AUTH, auth.id(), auth.practiceId());
  }
}
