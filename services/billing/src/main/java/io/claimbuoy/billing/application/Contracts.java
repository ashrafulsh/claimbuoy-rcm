package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ContractStore.Content;
import io.claimbuoy.billing.application.ContractStore.GivenWay;
import io.claimbuoy.billing.domain.Contract;
import io.claimbuoy.billing.domain.Contract.Head;
import io.claimbuoy.billing.domain.Contract.Status;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.pricing.CodeMatch;
import io.claimbuoy.billing.domain.pricing.Method;
import io.claimbuoy.billing.domain.pricing.PriceLine;
import io.claimbuoy.billing.domain.pricing.Term;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditNote;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Gatherers;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

public class Contracts {

  public enum Way {
    FEE_SCHEDULE,
    PERCENT_OF_CHARGE,
    FLAT
  }

  public record WantedTerm(
      Integer priority,
      List<String> codes,
      Way method,
      UUID feeSchedule,
      String percent,
      Long flatCents,
      boolean lesserOfCharge,
      String reducedTogether) {}

  public record Wanted(
      String name,
      LocalDate first,
      LocalDate last,
      List<String> reductions,
      List<WantedTerm> terms) {}

  private static final Pattern PERCENT = Pattern.compile("[0-9]{1,3}(\\.[0-9]{1,4})?");
  private static final Pattern GROUP = Pattern.compile("[A-Z0-9]{1,10}");
  private static final BigDecimal WHOLE = BigDecimal.valueOf(100);
  private static final int MOST_REDUCTIONS = 5;
  private static final int MOST_TERMS = 200;
  private static final int MOST_CODES = 200;
  private static final int MOST_CODES_OF_ALL = 2_000;
  private static final int CODES_OF_ONE_LINE = 20;
  private static final int LAST_PRIORITY = 9_999;

  private final ContractStore store;
  private final FeeScheduleStore schedules;
  private final PracticeStore practices;
  private final PayerStore payers;
  private final Audit audit;

  public Contracts(
      ContractStore store,
      FeeScheduleStore schedules,
      PracticeStore practices,
      PayerStore payers,
      Audit audit) {
    this.store = store;
    this.schedules = schedules;
    this.practices = practices;
    this.payers = payers;
    this.audit = audit;
  }

  @Audited(AuditAction.CONTRACT_ADDED)
  @Transactional
  public Contract add(UUID practice, UUID payer, Wanted wanted) {
    Faults faults =
        new Faults()
            .unless(
                practice != null && practices.find(practice).isPresent(),
                "#/practiceId",
                "Choose a practice from the list.")
            .unless(
                payer != null && payers.find(payer).isPresent(),
                "#/payerId",
                "Choose a payer from the list.");
    Content content = checked(faults, payer, wanted);
    store.lock(practice, payer);
    Contract added = get(store.add(practice, payer, content));
    note(added.head())
        .with(AuditField.PAYER, payer)
        .with(AuditField.NAME, content.name())
        .with(AuditField.EFFECTIVE, content.effective().text())
        .with(AuditField.TERMS, termsOf(added));
    return added;
  }

  @Audited(AuditAction.CONTRACT_CHANGED)
  @Transactional
  public Contract change(UUID id, String ifMatch, Wanted wanted) {
    Contract known = asRead(id, ifMatch);
    requireDraft(known.head());
    Content content = checked(new Faults(), known.head().payerId(), wanted);
    store.save(id, known.head().revision(), content);
    Contract changed = get(id);
    note(known.head())
        .changed(AuditField.NAME, known.head().name(), content.name())
        .changed(AuditField.EFFECTIVE, known.head().effective().text(), content.effective().text())
        .changed(AuditField.TERMS, termsOf(known), termsOf(changed));
    return changed;
  }

  @Audited(AuditAction.CONTRACT_ACTIVATED)
  @Transactional
  public Contract activate(UUID id, String ifMatch) {
    Head asked = get(id).head();
    store.lock(asked.practiceId(), asked.payerId());
    Contract known = asRead(id, ifMatch);
    requireDraft(known.head());
    if (known.terms().terms().isEmpty()) {
      throw refused("terms-missing", "Write at least one term before the contract is used.");
    }
    if (!schedules.use(known.terms().schedules())) {
      throw refused("fee-schedule-not-checked", "Load the file of every fee schedule first.");
    }
    if (store.wouldSplitAnother(id)) {
      throw refused(
          "days-inside-another",
          "Another version is in use before and after these days. Leave the last day empty.");
    }
    for (GivenWay other : store.giveWayTo(id)) {
      audit
          .note(AuditSubject.CONTRACT, other.id(), asked.practiceId())
          .changed(AuditField.STATUS, Status.ACTIVE, other.status())
          .changed(AuditField.EFFECTIVE, other.before().text(), other.after().text());
    }
    store.activate(id, known.head().revision());
    note(known.head())
        .with(AuditField.VERSION, known.head().version())
        .with(AuditField.EFFECTIVE, known.head().effective().text());
    return get(id);
  }

  @Audited(AuditAction.CONTRACT_ENDED)
  @Transactional
  public Contract end(UUID id, String ifMatch, LocalDate last) {
    Head known = asRead(id, ifMatch).head();
    if (known.status() != Status.ACTIVE) {
      throw refused("not-in-use", "Only a contract that is in use can be ended.");
    }
    Days days = known.effective();
    new Faults()
        .unless(
            last != null && days.contains(last),
            "#/lastDay",
            "Choose a day on which the contract is valid.")
        .raise();
    store.end(id, known.revision(), last);
    note(known).changed(AuditField.EFFECTIVE, days.text(), new Days(days.first(), last).text());
    return get(id);
  }

  @Transactional(readOnly = true)
  public Contract get(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  @Transactional(readOnly = true)
  public Page<Head> page(UUID practice, UUID payer, String cursor, Integer limit) {
    int size = Page.size(limit);
    return Page.of(
        store.before(practice, payer, Page.afterId(cursor), size + 1),
        size,
        head -> head.id().toString());
  }

  private Contract asRead(UUID id, String ifMatch) {
    Contract known = get(id);
    EntityTags.require(ifMatch, known.head().revision());
    return known;
  }

  private AuditNote note(Head head) {
    return audit.note(AuditSubject.CONTRACT, head.id(), head.practiceId());
  }

  private static void requireDraft(Head head) {
    if (head.status() != Status.DRAFT) {
      throw refused(
          "not-a-draft", "A contract that was in use never changes. Write its next version.");
    }
  }

  private Content checked(Faults faults, UUID payer, Wanted wanted) {
    List<WantedTerm> terms = wanted.terms();
    faults
        .text(wanted.name(), "#/name", 1, 60)
        .days(wanted.first(), wanted.last())
        .unless(
            wanted.reductions() != null
                && !wanted.reductions().isEmpty()
                && wanted.reductions().size() <= MOST_REDUCTIONS
                && wanted.reductions().stream()
                    .allMatch(
                        percent ->
                            isPercent(percent) && new BigDecimal(percent).compareTo(WHOLE) <= 0),
            "#/reductions",
            "Write 1 to 5 percents from 0 to 100, with up to 4 decimals.")
        .unless(
            terms != null
                && terms.size() <= MOST_TERMS
                && terms.stream().allMatch(Objects::nonNull),
            "#/terms",
            "Send a list of up to 200 terms.")
        .raise();
    Set<Integer> priorities = new HashSet<>();
    Set<UUID> known =
        schedules.ofPayer(
            payer,
            terms.stream()
                .map(WantedTerm::feeSchedule)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
    for (int at = 0; at < terms.size(); at++) {
      check(faults, "#/terms/" + at, terms.get(at), known);
      faults.unless(
          priorities.add(terms.get(at).priority()),
          "#/terms/" + at + "/priority",
          "Another term has this priority.");
    }
    faults
        .unless(
            terms.stream()
                    .map(WantedTerm::codes)
                    .filter(Objects::nonNull)
                    .mapToInt(List::size)
                    .sum()
                <= MOST_CODES_OF_ALL,
            "#/terms",
            "Write up to 2000 codes in all terms together. ZZ3* covers every code with this beginning.")
        .raise();
    return new Content(
        wanted.name(),
        new Days(wanted.first(), wanted.last()),
        wanted.reductions().stream().map(BigDecimal::new).toList(),
        terms.stream().map(Contracts::term).toList());
  }

  private static void check(Faults faults, String at, WantedTerm term, Set<UUID> known) {
    Way method = term.method();
    faults
        .unless(
            term.priority() != null && term.priority() >= 1 && term.priority() <= LAST_PRIORITY,
            at + "/priority",
            "Write a number from 1 to 9999.")
        .unless(
            term.codes() != null
                && !term.codes().isEmpty()
                && term.codes().size() <= MOST_CODES
                && term.codes().stream().allMatch(CodeMatch::isMask),
            at + "/codes",
            "Write 1 to 200 codes, beginnings such as ZZ3*, or * for all.")
        .unless(method != null, at + "/method", "Choose how the price is made.")
        .unless(
            method == Way.FEE_SCHEDULE
                ? term.feeSchedule() != null && known.contains(term.feeSchedule())
                : term.feeSchedule() == null,
            at + "/feeScheduleId",
            method == Way.FEE_SCHEDULE
                ? "Choose a fee schedule of this payer."
                : "Only a term with a fee schedule names one.")
        .unless(
            method == Way.FLAT ? term.percent() == null : isPercent(term.percent()),
            at + "/percent",
            method == Way.FLAT
                ? "A flat amount has no percent."
                : "Write a percent from 0 to 999.9999, with up to 4 decimals.")
        .unless(
            method == Way.FLAT
                ? term.flatCents() != null
                    && term.flatCents() >= 0
                    && term.flatCents() <= PriceLine.MOST_CENTS
                : term.flatCents() == null,
            at + "/flatCents",
            method == Way.FLAT
                ? "Write an amount from 0 to 99999999.99."
                : "Only a flat term has an amount.")
        .unless(
            term.reducedTogether() == null || GROUP.matcher(term.reducedTogether()).matches(),
            at + "/multipleProcedureGroup",
            "Write up to 10 capital letters or digits, or leave it empty.");
  }

  private static boolean isPercent(String text) {
    return text != null && PERCENT.matcher(text).matches();
  }

  private static Term term(WantedTerm wanted) {
    Method method =
        switch (wanted.method()) {
          case FEE_SCHEDULE ->
              new Method.FeeSchedule(wanted.feeSchedule(), new BigDecimal(wanted.percent()));
          case PERCENT_OF_CHARGE -> new Method.PercentOfCharge(new BigDecimal(wanted.percent()));
          case FLAT -> new Method.Flat(wanted.flatCents());
        };
    return new Term(
        wanted.priority(),
        new CodeMatch(wanted.codes()),
        method,
        wanted.lesserOfCharge(),
        wanted.reducedTogether());
  }

  private static List<String> termsOf(Contract contract) {
    return Stream.concat(
            Stream.of(
                contract.terms().reductions().stream()
                    .map(BigDecimal::toPlainString)
                    .collect(Collectors.joining(", ", "reductions ", ""))),
            contract.terms().terms().stream().flatMap(Contracts::linesOf))
        .toList();
  }

  private static Stream<String> linesOf(Term term) {
    String name = "term " + term.priority();
    return Stream.concat(
        Stream.of(
            "%s %s, not above the charge: %s, group %s"
                .formatted(name, term.method(), term.lesserOfCharge(), term.reducedTogether())),
        term.codes().masks().stream()
            .gather(Gatherers.windowFixed(CODES_OF_ONE_LINE))
            .map(codes -> name + " codes " + String.join(" ", codes)));
  }

  private static ErrorResponseException refused(String code, String detail) {
    return Problems.refusal(HttpStatus.CONFLICT, code, detail);
  }
}
