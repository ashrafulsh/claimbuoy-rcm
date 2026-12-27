package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.PayerRule;
import io.claimbuoy.billing.domain.pricing.CodeMatch;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.transaction.annotation.Transactional;

public class Payers {

  public record Details(
      String name,
      Payer.Kind kind,
      String claimFilingIndicator,
      boolean supportsAttachments,
      Payer.Status status) {}

  private static final Pattern ELECTRONIC_ID = Pattern.compile("[A-Z0-9]{2,20}");
  private static final Pattern FILING_INDICATOR = Pattern.compile("[A-Z0-9]{1,2}");
  private static final int LONGEST = 3650;
  private static final int MOST_LEVELS = 5;
  private static final int MOST_MASKS = 50;
  private static final int MOST_HOURS = 720;
  private static final int MOST_DAYS = 365;

  private final PayerStore store;
  private final ReferenceEvents events;
  private final Audit audit;

  public Payers(PayerStore store, ReferenceEvents events, Audit audit) {
    this.store = store;
    this.events = events;
    this.audit = audit;
  }

  @Audited(AuditAction.PAYER_ADDED)
  @Transactional
  public Payer add(String electronicId, Details wanted) {
    check(
            new Faults()
                .matches(
                    electronicId,
                    ELECTRONIC_ID,
                    "#/electronicId",
                    "Write 2 to 20 capital letters or digits."),
            wanted)
        .raise();
    Payer added =
        store.add(
            electronicId,
            wanted.name(),
            wanted.kind(),
            wanted.claimFilingIndicator(),
            wanted.supportsAttachments());
    audit
        .note(AuditSubject.PAYER, added.id(), null)
        .with(AuditField.CODE, electronicId)
        .with(AuditField.NAME, wanted.name())
        .with(AuditField.KIND, wanted.kind())
        .with(AuditField.FILING_INDICATOR, wanted.claimFilingIndicator())
        .with(AuditField.ATTACHMENTS, wanted.supportsAttachments());
    events.changed(added, List.of());
    return added;
  }

  @Audited(AuditAction.PAYER_CHANGED)
  @Transactional
  public Payer change(UUID id, String ifMatch, Details wanted) {
    Payer known = get(id);
    EntityTags.require(ifMatch, known.version());
    check(new Faults(), wanted)
        .unless(wanted.status() != null, "#/status", "Choose a state.")
        .raise();
    audit
        .note(AuditSubject.PAYER, id, null)
        .changed(AuditField.NAME, known.name(), wanted.name())
        .changed(AuditField.KIND, known.kind(), wanted.kind())
        .changed(
            AuditField.FILING_INDICATOR,
            known.claimFilingIndicator(),
            wanted.claimFilingIndicator())
        .changed(AuditField.ATTACHMENTS, known.supportsAttachments(), wanted.supportsAttachments())
        .changed(AuditField.STATUS, known.status(), wanted.status());
    return announced(
        store.save(
            new Payer(
                id,
                known.electronicId(),
                wanted.name(),
                wanted.kind(),
                wanted.claimFilingIndicator(),
                wanted.supportsAttachments(),
                wanted.status(),
                known.version())));
  }

  @Audited(AuditAction.PAYER_RULE_ADDED)
  @Transactional
  public PayerRule addRule(
      UUID payer, String ifMatch, LocalDate first, LocalDate last, PayerRule.Terms terms) {
    Payer known = get(payer);
    check(first, last, terms);
    EntityTags.require(ifMatch, known.version());
    PayerRule added = store.addRule(payer, new Days(first, last), terms);
    audit
        .note(AuditSubject.PAYER, payer, null)
        .with(AuditField.RULE, added.id())
        .with(AuditField.EFFECTIVE, added.effective().text())
        .with(AuditField.TERMS, terms.toString());
    announced(store.save(known));
    return added;
  }

  @Audited(AuditAction.PAYER_RULE_CHANGED)
  @Transactional
  public PayerRule changeRule(
      UUID payer,
      UUID rule,
      String ifMatch,
      LocalDate first,
      LocalDate last,
      PayerRule.Terms terms) {
    Payer known = get(payer);
    PayerRule before =
        store.rules(payer).stream()
            .filter(one -> one.id().equals(rule))
            .findFirst()
            .orElseThrow(Problems::notFound);
    check(first, last, terms);
    EntityTags.require(ifMatch, known.version());
    PayerRule changed = store.saveRule(payer, new PayerRule(rule, new Days(first, last), terms));
    audit
        .note(AuditSubject.PAYER, payer, null)
        .with(AuditField.RULE, rule)
        .changed(AuditField.EFFECTIVE, before.effective().text(), changed.effective().text())
        .changed(AuditField.TERMS, before.terms().toString(), terms.toString());
    announced(store.save(known));
    return changed;
  }

  @Transactional(readOnly = true)
  public Payer get(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  @Transactional(readOnly = true)
  public List<PayerRule> rules(UUID payer, LocalDate on) {
    get(payer);
    return store.rules(payer).stream()
        .filter(rule -> on == null || rule.effective().contains(on))
        .toList();
  }

  @Transactional(readOnly = true)
  public Page<Payer> page(String text, String cursor, Integer limit) {
    if (text != null) {
      new Faults().search(text, "#/q", 60).raise();
    }
    int size = Page.size(limit);
    return Page.of(store.after(Page.after(cursor), text, size + 1), size, Payer::electronicId);
  }

  private Payer announced(Payer payer) {
    events.changed(payer, store.rules(payer.id()));
    return payer;
  }

  private static Faults check(Faults faults, Details wanted) {
    return faults
        .text(wanted.name(), "#/name", 1, 60)
        .unless(wanted.kind() != null, "#/kind", "Choose a kind.")
        .matches(
            wanted.claimFilingIndicator(),
            FILING_INDICATOR,
            "#/claimFilingIndicator",
            "Write 1 or 2 capital letters or digits.");
  }

  private static void check(LocalDate first, LocalDate last, PayerRule.Terms terms) {
    new Faults()
        .days(first, last)
        .unless(terms.filingUnit() != null, "#/filingUnit", "Choose days or years.")
        .unless(isUsual(terms.filingValue()), "#/filingValue", "Write a number from 1 to 3650.")
        .unless(
            terms.secondaryFilingBasis() != null, "#/secondaryFilingBasis", "Choose a first day.")
        .unless(terms.correctedClaimPolicy() != null, "#/correctedClaimPolicy", "Choose a way.")
        .unless(
            isUsual(terms.correctedFilingDays()),
            "#/correctedFilingDays",
            "Write a number from 1 to 3650.")
        .unless(terms.authorizations().route() != null, "#/priorAuthRoute", "Choose a way.")
        .unless(
            terms.authorizations().requiredFor().size() <= MOST_MASKS
                && terms.authorizations().requiredFor().stream().allMatch(CodeMatch::isMask),
            "#/authRequiredFor",
            "Write up to 50 codes such as ZZ301, beginnings such as ZZ3*, or * for all.")
        .unless(
            isMissingOrUpTo(terms.authorizations().urgentHours(), MOST_HOURS),
            "#/authUrgentHours",
            "Write a number from 1 to 720, or leave it empty.")
        .unless(
            isMissingOrUpTo(terms.authorizations().standardDays(), MOST_DAYS),
            "#/authStandardDays",
            "Write a number from 1 to 365, or leave it empty.")
        .unless(
            terms.appealLevels().size() <= MOST_LEVELS
                && terms.appealLevels().stream()
                    .allMatch(level -> isUsual(level.days()) && level.basis() != null),
            "#/appealLevels",
            "Write up to 5 levels, each with 1 to 3650 days and what they count from.")
        .unless(
            terms.noticePresumedDays() >= 0 && terms.noticePresumedDays() <= 60,
            "#/noticePresumedDays",
            "Write a number from 0 to 60.")
        .unless(
            terms.overpaymentDays() == null || isUsual(terms.overpaymentDays()),
            "#/overpaymentDays",
            "Write a number from 1 to 3650, or leave it empty.")
        .unless(
            isMissingOrUpTo(terms.patience().fileAnswerHours(), MOST_HOURS),
            "#/fileAnswerHours",
            "Write a number from 1 to 720.")
        .unless(
            isMissingOrUpTo(terms.patience().claimAnswerDays(), MOST_DAYS),
            "#/claimAnswerDays",
            "Write a number from 1 to 365.")
        .unless(
            isMissingOrUpTo(terms.patience().decisionDays(), MOST_DAYS),
            "#/decisionDays",
            "Write a number from 1 to 365.")
        .raise();
  }

  private static boolean isMissingOrUpTo(Integer value, int most) {
    return value == null || value >= 1 && value <= most;
  }

  private static boolean isUsual(int days) {
    return days >= 1 && days <= LONGEST;
  }
}
