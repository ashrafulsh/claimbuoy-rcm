package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.RuleSetStore.Head;
import io.claimbuoy.billing.application.RuleSetStore.InUse;
import io.claimbuoy.billing.application.RuleSetStore.KeptRule;
import io.claimbuoy.billing.application.RuleSetStore.State;
import io.claimbuoy.billing.application.RuleSetStore.TestRun;
import io.claimbuoy.billing.application.RuleSetStore.TestState;
import io.claimbuoy.billing.application.RuleSetStore.Tried;
import io.claimbuoy.billing.domain.scrub.ScrubFacts;
import io.claimbuoy.billing.domain.scrub.ScrubFinding;
import io.claimbuoy.billing.domain.scrub.ScrubRule;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditNote;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Gatherers;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

public class RuleSets {

  public record Compiled(UUID id, ScrubRule rule) {}

  public record InForce(UUID id, int number, List<Compiled> rules) {
    public InForce {
      rules = List.copyOf(rules);
    }

    public Map<UUID, List<ScrubFinding>> findings(ScrubFacts facts, Instant now) {
      var subject = facts.subject(now);
      return rules.stream()
          .collect(Collectors.toMap(Compiled::id, one -> one.rule().findings(subject)));
    }
  }

  public record Detail(Head head, List<KeptRule> rules) {
    public Detail {
      rules = List.copyOf(rules);
    }
  }

  public record Tested(TestRun run, Map<UUID, RuleSetStore.Visit> visits) {
    public Tested {
      visits = Map.copyOf(visits);
    }
  }

  private record SetOf(UUID tenant, UUID set) {}

  private static final Logger LOG = LoggerFactory.getLogger(RuleSets.class);
  private static final int MOST_RULES = 200;
  private static final int MOST_VISITS = 5_000;
  private static final int AT_ONCE = 200;
  private static final int EXAMPLES = 5;
  private static final int MOST_KEPT = 500;
  private static final double OFTEN = 0.25;
  private static final LocalDate ALWAYS = LocalDate.of(2000, 1, 1);

  private final RuleSetStore store;
  private final ScrubStore visits;
  private final RulesCache cache;
  private final RuleTester tester;
  private final List<ScrubRule.Wanted> base;
  private final Audit audit;
  private final Clock clock;
  private final TransactionTemplate transaction;
  private final Map<SetOf, InForce> compiled = new ConcurrentHashMap<>();

  public RuleSets(
      RuleSetStore store,
      ScrubStore visits,
      RulesCache cache,
      RuleTester tester,
      List<ScrubRule.Wanted> base,
      Audit audit,
      Clock clock,
      TransactionTemplate transaction) {
    this.store = store;
    this.visits = visits;
    this.cache = cache;
    this.tester = tester;
    this.base = List.copyOf(base);
    this.audit = audit;
    this.clock = clock;
    this.transaction = transaction;
  }

  @NotAudited(because = "rules name no patient")
  @Transactional
  public InForce inForce(LocalDate day) {
    InUse used = store.inUse(day).orElseGet(() -> begin(day));
    SetOf key = new SetOf(TenantContext.require().tenant(), used.id());
    InForce known = compiled.get(key);
    if (known != null) {
      return known;
    }
    InForce read =
        new InForce(
            used.id(), used.number(), compile(cache.of(used, () -> store.rules(used.id()))));
    if (compiled.size() >= MOST_KEPT) {
      compiled.clear();
    }
    compiled.put(key, read);
    return read;
  }

  private InUse begin(LocalDate day) {
    store.lock();
    return store
        .inUse(day)
        .orElseGet(
            () -> {
              store.install(base, ALWAYS, "The rules that come with ClaimBuoy", clock.instant());
              return store.inUse(day).orElseThrow();
            });
  }

  private static List<Compiled> compile(List<KeptRule> rules) {
    return rules.stream()
        .sorted(Comparator.comparing(one -> one.rule().code()))
        .map(one -> new Compiled(one.id(), compiled(one.rule())))
        .toList();
  }

  private static ScrubRule compiled(ScrubRule.Wanted wanted) {
    ScrubRule.Read read = wanted.read();
    return read.faults().isEmpty() ? read.rule() : wanted.unreadable();
  }

  @NotAudited(because = "rules name no patient")
  @Transactional
  public Page<Head> page(String cursor, Integer limit) {
    inForce(today());
    int size = Page.size(limit);
    String after = Page.after(cursor);
    if (!after.isEmpty() && !after.matches("[0-9]{1,9}")) {
      throw Page.wrongCursor();
    }
    return Page.of(
        store.page(after.isEmpty() ? null : Integer.valueOf(after), size + 1),
        size,
        head -> String.valueOf(head.number()));
  }

  @NotAudited(because = "rules name no patient")
  @Transactional(readOnly = true)
  public Detail get(UUID id) {
    return new Detail(found(id), store.rules(id));
  }

  @Audited(AuditAction.RULE_SET_ADDED)
  @Transactional
  public Detail copy(UUID from) {
    Head known = found(from);
    store.lock();
    if (store.draft().isPresent()) {
      throw refused("draft-there", "There is a draft already. Change that one.");
    }
    UUID added = store.copy(from);
    Detail detail = get(added);
    note(detail.head()).with(AuditField.VERSION, known.number());
    return detail;
  }

  @Audited(AuditAction.RULE_SET_CHANGED)
  @Transactional
  public Detail add(UUID set, String ifMatch, ScrubRule.Wanted wanted) {
    Detail known = draft(set, ifMatch);
    new Faults()
        .unless(known.rules().size() < MOST_RULES, "#/code", "A set has at most 200 rules.")
        .raise();
    checked(known, null, wanted);
    store.add(set, wanted);
    return changed(known.head(), null, wanted);
  }

  @Audited(AuditAction.RULE_SET_CHANGED)
  @Transactional
  public Detail change(UUID set, UUID rule, String ifMatch, ScrubRule.Wanted wanted) {
    Detail known = draft(set, ifMatch);
    ScrubRule.Wanted before = rule(known, rule);
    checked(known, rule, wanted);
    store.change(set, rule, wanted);
    return changed(known.head(), before, wanted);
  }

  @Audited(AuditAction.RULE_SET_CHANGED)
  @Transactional
  public Detail remove(UUID set, UUID rule, String ifMatch) {
    Detail known = draft(set, ifMatch);
    ScrubRule.Wanted before = rule(known, rule);
    store.remove(set, rule);
    return changed(known.head(), before, null);
  }

  private static ScrubRule.Wanted rule(Detail known, UUID rule) {
    return known.rules().stream()
        .filter(one -> one.id().equals(rule))
        .map(KeptRule::rule)
        .findFirst()
        .orElseThrow(Problems::notFound);
  }

  private static void checked(Detail known, UUID rule, ScrubRule.Wanted wanted) {
    Faults faults = new Faults();
    wanted.read().faults().forEach(one -> faults.unless(false, one.pointer(), one.detail()));
    faults
        .unless(
            known.rules().stream()
                .filter(one -> !one.id().equals(rule))
                .noneMatch(one -> one.rule().code().equals(wanted.code())),
            "#/code",
            "Another rule of this set has this code.")
        .raise();
  }

  private Detail changed(Head known, ScrubRule.Wanted before, ScrubRule.Wanted after) {
    if (!store.touch(known.id(), known.version())) {
      throw EntityTags.stale();
    }
    note(known)
        .with(AuditField.CODE, before == null ? after.code() : before.code())
        .changed(AuditField.RULE, text(before), text(after));
    return get(known.id());
  }

  private static String text(ScrubRule.Wanted rule) {
    return rule == null
        ? null
        : "%s %s %s %s %s"
            .formatted(
                rule.code(), rule.severity(), rule.payers(), rule.practices(), rule.condition());
  }

  @Audited(AuditAction.RULE_SET_TESTED)
  @Transactional
  public TestRun beginTest(UUID set, String ifMatch) {
    Detail known = draft(set, ifMatch);
    UUID run = store.beginTest(set, known.head().version(), clock.instant());
    tester.test(run);
    note(known.head()).with(AuditField.COUNT, known.rules().size());
    return store.test(run).orElseThrow();
  }

  @NotAudited(because = "it shows visits only to people of their practice")
  @Transactional(readOnly = true)
  public Tested newestTest(UUID set) {
    found(set);
    TestRun run = store.newestTest(set).orElseThrow(Problems::notFound);
    Set<UUID> named =
        run.results().stream()
            .flatMap(one -> Stream.concat(one.addedVisits().stream(), one.lostVisits().stream()))
            .collect(Collectors.toSet());
    return new Tested(
        run,
        named.isEmpty()
            ? Map.of()
            : store.visits(List.copyOf(named)).stream()
                .collect(Collectors.toMap(RuleSetStore.Visit::id, Function.identity())));
  }

  @NotAudited(because = "the request of the test is recorded")
  public void test(UUID testRun) {
    TestRun run =
        transaction.execute(status -> store.test(testRun)).orElseThrow(Problems::notFound);
    if (run.state() != TestState.RUNNING) {
      return;
    }
    try {
      compareAll(run);
    } catch (RuntimeException broken) {
      LOG.atError()
          .addKeyValue("failure", broken.getClass().getSimpleName())
          .log("a test of scrub rules failed");
      transaction.executeWithoutResult(
          status -> store.endTest(testRun, TestState.FAILED, 0, List.of(), clock.instant()));
    }
  }

  private void compareAll(TestRun run) {
    InForce now = transaction.execute(status -> inForce(today()));
    InForce next =
        new InForce(
            run.ruleSet(), 0, compile(transaction.execute(status -> store.rules(run.ruleSet()))));
    List<UUID> latest = transaction.execute(status -> visits.latestFinal(MOST_VISITS));
    Map<String, Trial> trials = new TreeMap<>();
    latest.stream()
        .gather(Gatherers.windowFixed(AT_ONCE))
        .forEach(
            slice ->
                transaction
                    .execute(status -> visits.facts(slice))
                    .forEach(facts -> compare(facts, now, next, trials)));
    List<Tried> results = trials.values().stream().map(Trial::told).toList();
    transaction.executeWithoutResult(
        status -> store.endTest(run.id(), TestState.DONE, latest.size(), results, clock.instant()));
  }

  private void compare(ScrubFacts facts, InForce now, InForce next, Map<String, Trial> trials) {
    Instant at = clock.instant();
    Map<String, ScrubRule.Severity> before = fired(now, facts, at);
    Map<String, ScrubRule.Severity> after = fired(next, facts, at);
    before.forEach(
        (code, severity) ->
            trials
                .computeIfAbsent(code, key -> new Trial(key, severity))
                .lost(after.containsKey(code) ? null : facts.encounter()));
    after.forEach(
        (code, severity) ->
            trials
                .computeIfAbsent(code, key -> new Trial(key, severity))
                .fired(severity, before.containsKey(code) ? null : facts.encounter()));
  }

  private static Map<String, ScrubRule.Severity> fired(InForce set, ScrubFacts facts, Instant at) {
    Map<String, ScrubRule.Severity> fired = new TreeMap<>();
    set.findings(facts, at)
        .values()
        .forEach(all -> all.forEach(one -> fired.put(one.code(), one.severity())));
    return fired;
  }

  private static final class Trial {

    private final String code;
    private final List<UUID> addedVisits = new ArrayList<>();
    private final List<UUID> lostVisits = new ArrayList<>();
    private ScrubRule.Severity severity;
    private int total;
    private int added;
    private int gone;

    Trial(String code, ScrubRule.Severity severity) {
      this.code = code;
      this.severity = severity;
    }

    void fired(ScrubRule.Severity now, UUID isNew) {
      severity = now;
      total++;
      if (isNew != null) {
        added++;
        remember(addedVisits, isNew);
      }
    }

    void lost(UUID isGone) {
      if (isGone != null) {
        gone++;
        remember(lostVisits, isGone);
      }
    }

    private static void remember(List<UUID> all, UUID one) {
      if (all.size() < EXAMPLES) {
        all.add(one);
      }
    }

    Tried told() {
      return new Tried(code, severity, total, added, gone, addedVisits, lostVisits);
    }
  }

  @Audited(AuditAction.RULE_SET_PUBLISHED)
  @Transactional
  public Detail publish(
      UUID set, String ifMatch, LocalDate from, String note, boolean isOftenAccepted) {
    store.lock();
    Detail known = draft(set, ifMatch);
    LocalDate today = today();
    LocalDate first = from == null ? today : from;
    new Faults()
        .unless(
            !first.isBefore(today) && !first.isAfter(today.plusYears(1)),
            "#/effectiveFrom",
            "Choose today or a day of the next 12 months.")
        .unless(
            note == null || !note.isBlank() && note.length() <= 200,
            "#/note",
            "Write up to 200 signs.")
        .raise();
    if (known.rules().isEmpty()) {
      throw refused("no-rules", "Write at least one rule before the set is used.");
    }
    TestRun run =
        store
            .newestTest(set)
            .filter(one -> one.state() == TestState.DONE)
            .filter(one -> one.setVersion() == known.head().version())
            .orElseThrow(
                () ->
                    refused(
                        "test-run-needed",
                        "Run a test first. The rules changed since the last one, or there is none."));
    Optional<Tried> often =
        run.results().stream()
            .filter(one -> one.total() > run.encounters() * OFTEN)
            .max(Comparator.comparingInt(Tried::total));
    if (often.isPresent() && !isOftenAccepted) {
      throw refused(
          "fires-often",
          "Rule %s fires on %d of %d visits. Agree to that before the set is used."
              .formatted(often.get().code(), often.get().total(), run.encounters()));
    }
    store.publish(set, first, note, clock.instant(), today.minusDays(1));
    Head now = found(set);
    note(now)
        .with(AuditField.VERSION, now.number())
        .with(AuditField.EFFECTIVE, first.toString())
        .with(AuditField.COUNT, known.rules().size());
    return get(set);
  }

  private LocalDate today() {
    Instant now = clock.instant();
    return store.zones().stream()
        .map(zone -> LocalDate.ofInstant(now, ZoneId.of(zone)))
        .min(Comparator.naturalOrder())
        .orElseGet(() -> LocalDate.ofInstant(now, ZoneOffset.UTC));
  }

  private Detail draft(UUID id, String ifMatch) {
    Detail known = get(id);
    EntityTags.require(ifMatch, known.head().version());
    if (known.head().state() != State.DRAFT) {
      throw refused("not-a-draft", "A set that was published never changes. Copy it first.");
    }
    return known;
  }

  private Head found(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  private AuditNote note(Head head) {
    return audit.note(AuditSubject.RULE_SET, head.id(), null);
  }

  private static ErrorResponseException refused(String code, String detail) {
    return Problems.refusal(HttpStatus.CONFLICT, code, detail);
  }
}
