package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimStore.Batch;
import io.claimbuoy.billing.application.ClaimStore.BatchState;
import io.claimbuoy.billing.application.ClaimStore.Dispatch;
import io.claimbuoy.billing.application.ClaimStore.Head;
import io.claimbuoy.billing.application.ClaimStore.Leaving;
import io.claimbuoy.billing.application.ClaimStore.Moved;
import io.claimbuoy.billing.application.ClaimStore.NewSubmission;
import io.claimbuoy.billing.application.ClaimStore.Omission;
import io.claimbuoy.billing.application.ClaimStore.Prepared;
import io.claimbuoy.billing.application.ClaimStore.Reject;
import io.claimbuoy.billing.application.ClaimStore.Step;
import io.claimbuoy.billing.application.ClaimStore.Task;
import io.claimbuoy.billing.application.ClaimStore.Try;
import io.claimbuoy.billing.application.ClaimStore.Turned;
import io.claimbuoy.billing.domain.PayerRule;
import io.claimbuoy.billing.domain.claim.ClaimState;
import io.claimbuoy.billing.domain.claim.FrequencyPolicy;
import io.claimbuoy.billing.domain.claim.FrequencyPolicy.Answer;
import io.claimbuoy.billing.domain.claim.FrequencyPolicy.Last;
import io.claimbuoy.billing.domain.claim.FrequencyPolicy.Wanted;
import io.claimbuoy.billing.domain.claim.Pcn;
import io.claimbuoy.billing.domain.claim.SubmissionState;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Problems;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

public class Submissions {

  public static final int MOST = 5_000;

  public record Sent(List<Batch> batches, List<UUID> skipped) {
    public Sent {
      batches = List.copyOf(batches);
      skipped = List.copyOf(skipped);
    }
  }

  public record Left(UUID submission, String field, String code) {}

  public record Contents(UUID practice, String submitter, List<Leaving> claims, UUID next) {
    public Contents {
      claims = List.copyOf(claims);
    }
  }

  private static final int CHUNK = 500;
  private static final int MOST_AT_ONCE = 200;
  private static final int MOST_TRIES = 5;
  private static final Map<String, ClaimState> SPECIAL =
      Map.of(
          "NOTHING_PASSED_ON", ClaimState.VOIDED,
          "PRIMARY_UNPOSTED", ClaimState.VOIDED,
          "PRIOR_RESULT_CHANGED", ClaimState.DRAFT);

  private final ClaimStore store;
  private final PracticeStore practices;
  private final PracticeAddresses addresses;
  private final PayerStore payers;
  private final ClaimEvents events;
  private final RandomGenerator random;
  private final MeterRegistry metrics;
  private final Audit audit;
  private final Clock clock;
  private final Map<UUID, Instant> oldest = new ConcurrentHashMap<>();

  public Submissions(
      ClaimStore store,
      PracticeStore practices,
      PracticeAddresses addresses,
      PayerStore payers,
      ClaimEvents events,
      RandomGenerator random,
      MeterRegistry metrics,
      Audit audit,
      Clock clock) {
    this.store = store;
    this.practices = practices;
    this.addresses = addresses;
    this.payers = payers;
    this.events = events;
    this.random = random;
    this.metrics = metrics;
    this.audit = audit;
    this.clock = clock;
    metrics.gauge(
        "cb.claim.queue.oldest.seconds",
        oldest,
        known ->
            known.values().stream()
                .mapToLong(since -> Duration.between(since, clock.instant()).toSeconds())
                .max()
                .orElse(0));
  }

  @Audited(AuditAction.CLAIMS_SENT)
  @Transactional
  public Sent send(UUID practice, List<UUID> chosen, boolean isAllReady, UUID payer) {
    Faults faults = new Faults().unless(practice != null, "#/practiceId", "Choose a client.");
    if (isAllReady) {
      faults.unless(
          chosen == null || chosen.isEmpty(),
          "#/claimIds",
          "Send claims or all of them, not both.");
    } else {
      faults
          .list(chosen, "#/claimIds", 1, MOST)
          .unless(payer == null, "#/payerId", "Send claims or a payer, not both.");
    }
    faults.raise();
    practices.find(practice).orElseThrow(Problems::notFound);
    addresses.requireComplete(practice);
    List<UUID> wanted =
        isAllReady
            ? store.ready(practice, payer, MOST)
            : chosen.stream().distinct().sorted().toList();
    if (wanted.isEmpty()) {
      throw nothing();
    }
    List<Moved> queued = new ArrayList<>();
    for (List<UUID> part : parts(wanted)) {
      queued.addAll(
          queue(practice, store.holdSendable(part), Set.of(ClaimState.READY), "QUEUED", Map.of()));
    }
    if (queued.isEmpty()) {
      throw nothing();
    }
    Map<UUID, UUID> batches = batches(practice, queued);
    for (List<Moved> part : parts(queued)) {
      submit(batches, part, Answer.NEW, null);
    }
    Set<UUID> taken = queued.stream().map(Moved::claim).collect(Collectors.toSet());
    return new Sent(
        begun(practice, batches.values()),
        wanted.stream().filter(one -> !taken.contains(one)).toList());
  }

  private static <T> List<List<T>> parts(List<T> all) {
    return IntStream.iterate(0, from -> from < all.size(), from -> from + CHUNK)
        .mapToObj(from -> all.subList(from, Math.min(from + CHUNK, all.size())))
        .toList();
  }

  private Map<UUID, UUID> batches(UUID practice, List<Moved> claims) {
    return store.addBatches(
        practice,
        claims.stream()
            .collect(Collectors.groupingBy(Moved::payer, Collectors.summingInt(one -> 1))));
  }

  private static ErrorResponseException nothing() {
    return Problems.refusal(
        HttpStatus.CONFLICT, "nothing-ready", "None of these claims is ready to be sent.");
  }

  private List<Batch> begun(UUID practice, Collection<UUID> batches) {
    List<Batch> begun = store.batches(batches);
    events.send(begun);
    begun.forEach(
        one ->
            audit
                .note(AuditSubject.CLAIM_BATCH, one.id(), practice)
                .with(AuditField.COUNT, one.claims()));
    return begun;
  }

  private List<Moved> queue(
      UUID practice,
      List<UUID> claims,
      Set<ClaimState> from,
      String kind,
      Map<String, String> detail) {
    Instant now = clock.instant();
    List<Moved> moved =
        store.move(
            claims.stream()
                .map(
                    claim ->
                        new Step(claim, ClaimState.QUEUED, kind, null, detail, null, null, null))
                .toList(),
            from,
            now);
    if (moved.stream().anyMatch(one -> !one.practice().equals(practice))) {
      throw Problems.notFound();
    }
    events.moved(moved, now);
    return moved;
  }

  private void submit(
      Map<UUID, UUID> batches, List<Moved> claims, Answer frequency, String payerNumber) {
    Map<UUID, Prepared> contents = store.prepare(claims.stream().map(Moved::claim).toList());
    submit(batches, claims, contents, frequency, payerNumber, MOST_TRIES);
  }

  private void submit(
      Map<UUID, UUID> batches,
      List<Moved> claims,
      Map<UUID, Prepared> contents,
      Answer frequency,
      String payerNumber,
      int tries) {
    if (tries == 0) {
      throw new IllegalStateException("no free control number");
    }
    Set<UUID> taken =
        store.submit(
            claims.stream()
                .map(
                    one ->
                        new NewSubmission(
                            UUID.randomUUID(),
                            batches.get(one.payer()),
                            one.claim(),
                            Pcn.next(random),
                            frequency.code(),
                            payerNumber,
                            one.from(),
                            contents.get(one.claim())))
                .toList());
    List<Moved> open = claims.stream().filter(one -> !taken.contains(one.claim())).toList();
    if (!open.isEmpty()) {
      submit(batches, open, contents, frequency, payerNumber, tries - 1);
    }
  }

  @Audited(AuditAction.CLAIM_CORRECTED)
  @Transactional
  public Batch correct(UUID claim, String ifMatch, String reason, boolean isAskedForNew) {
    return again(claim, ifMatch, Wanted.CORRECT, reason, isAskedForNew);
  }

  @Audited(AuditAction.CLAIM_VOIDED)
  @Transactional
  public Batch makeVoid(UUID claim, String ifMatch, String reason) {
    return again(claim, ifMatch, Wanted.VOID, reason, false);
  }

  private Batch again(
      UUID id, String ifMatch, Wanted wanted, String reason, boolean isAskedForNew) {
    Head claim = store.find(id).orElseThrow(Problems::notFound);
    EntityTags.require(ifMatch, claim.version());
    new Faults().text(reason, "#/reason", 1, 200).raise();
    Answer answer =
        FrequencyPolicy.of(
            Last.of(claim.state()),
            rule(claim).correctedClaimPolicy(),
            wanted,
            claim.payerNumber() != null,
            isAskedForNew);
    if (answer.code() == null) {
      throw refused(answer);
    }
    addresses.requireComplete(claim.practice());
    List<Moved> moved =
        queue(
            claim.practice(),
            List.of(id),
            Set.of(claim.state()),
            answer.name(),
            Map.of("reason", reason));
    if (moved.isEmpty()) {
      throw EntityTags.stale();
    }
    Map<UUID, UUID> batches = batches(claim.practice(), moved);
    submit(batches, moved, answer, answer == Answer.NEW ? null : claim.payerNumber());
    audit
        .note(AuditSubject.CLAIM, id, claim.practice())
        .with(AuditField.KIND, answer)
        .with(AuditField.REASON, "given");
    return begun(claim.practice(), batches.values()).getFirst();
  }

  private PayerRule.Terms rule(Head claim) {
    return payers.rules(claim.payer()).stream()
        .filter(rule -> rule.effective().contains(claim.serviceDate()))
        .findFirst()
        .map(PayerRule::terms)
        .orElseThrow(
            () ->
                Problems.refusal(
                    HttpStatus.CONFLICT,
                    "payer-rule-missing",
                    "This payer has no rule for the date of service. Add one first."));
  }

  private static ErrorResponseException refused(Answer answer) {
    return switch (answer) {
      case APPEAL_INSTEAD ->
          unprocessable(
              "appeal-instead",
              "This payer takes no corrected claims. Appeal, or say that the payer asked for a new claim.");
      case VOID_NOT_ACCEPTED ->
          unprocessable(
              "void-not-accepted",
              "This payer takes no void by file. Give the money back with a refund and note the call or letter.");
      case PAYER_NUMBER_MISSING ->
          unprocessable(
              "payer-number-missing",
              "The payer's number of this claim is not known. Ask the payer for its status first.");
      case VOIDED_ALREADY ->
          Problems.refusal(HttpStatus.CONFLICT, "claim-voided", "This claim was voided.");
      case ANSWER_OPEN ->
          Problems.refusal(
              HttpStatus.CONFLICT, "answer-open", "The payer has not answered this claim yet.");
      default ->
          Problems.refusal(
              HttpStatus.CONFLICT,
              "claim-not-decided",
              "No payer decided this claim yet. Send it like any other claim.");
    };
  }

  private static ErrorResponseException unprocessable(String code, String detail) {
    return Problems.refusal(HttpStatus.UNPROCESSABLE_CONTENT, code, detail);
  }

  @NotAudited(because = "the person who sent the batch is on record")
  @Transactional(readOnly = true)
  public Contents contents(UUID batch, UUID after) {
    Dispatch known = store.dispatch(batch).orElseThrow(Problems::notFound);
    List<Leaving> found = store.leaving(batch, after, MOST_AT_ONCE);
    return new Contents(
        known.practice(),
        known.submitter(),
        found,
        found.size() < MOST_AT_ONCE ? null : found.getLast().id());
  }

  @NotAudited(because = "it repeats what the exchange says")
  @Transactional
  public void sent(UUID batch, Instant at) {
    if (!store.turnBatch(batch, BatchState.SENT, null, at)) {
      return;
    }
    List<Turned> turned = store.turn(batch, null, SubmissionState.SUBMITTED);
    Instant now = clock.instant();
    events.moved(
        store.move(
            turned.stream()
                .filter(Turned::isNewest)
                .map(one -> step(one.sent(), ClaimState.SUBMITTED, "SENT", Map.of(), null, null))
                .toList(),
            Set.of(ClaimState.QUEUED),
            now),
        now);
    List<Try> tries = turned.stream().map(Turned::sent).toList();
    events.submitted(tries, at);
    count(metrics, tries);
  }

  static void count(MeterRegistry metrics, List<Try> tries) {
    tries.forEach(
        one ->
            metrics
                .counter("cb.claims.submitted", "payer_kind", one.payerKind().name())
                .increment());
  }

  @NotAudited(because = "it measures and names nobody")
  @Transactional(readOnly = true)
  public void measure() {
    UUID tenant = TenantContext.require().tenant();
    store
        .oldestQueued()
        .ifPresentOrElse(since -> oldest.put(tenant, since), () -> oldest.remove(tenant));
  }

  @NotAudited(because = "it repeats what the exchange says")
  @Transactional
  public void held(UUID batch, BatchState state, String code, Instant at) {
    store.turnBatch(batch, state, code, at);
  }

  @NotAudited(because = "it repeats what the exchange says")
  @Transactional
  public void abandoned(UUID batch, Instant at) {
    store.holdVisits(batch);
    if (store.turnBatch(batch, BatchState.ABANDONED, null, at)) {
      giveBack(
          store.turn(batch, null, SubmissionState.ABANDONED),
          "NOT_SENT",
          one -> one.hasErrors() ? ClaimState.SCRUB_FAILED : ClaimState.READY,
          one -> "The batch was not sent.",
          one -> null);
    }
  }

  @NotAudited(because = "it repeats what the exchange says")
  @Transactional
  public void arrivedLate(UUID batch) {
    store.arrivedLate(
        batch,
        "The clearinghouse took a file that was marked as not sent. This claim may be there twice.",
        clock.instant());
  }

  @NotAudited(because = "it repeats what the exchange says")
  @Transactional
  public void omitted(UUID batch, List<Left> left, Instant at) {
    store.holdVisits(batch);
    Map<UUID, Left> why =
        left.stream().collect(Collectors.toMap(Left::submission, Function.identity(), (a, b) -> a));
    List<Turned> turned = store.turn(batch, why.keySet(), SubmissionState.OMITTED);
    Function<Turned, Left> of = one -> why.get(one.sent().submission());
    List<Omission> findings = new ArrayList<>();
    turned.stream()
        .filter(Turned::isNewest)
        .map(of)
        .filter(one -> !SPECIAL.containsKey(one.code()))
        .forEach(one -> findings.add(FileFault.of(one)));
    if (!findings.isEmpty()) {
      store.omitted(findings, clock.instant());
    }
    giveBack(
        turned,
        "LEFT_OUT",
        one -> SPECIAL.getOrDefault(of.apply(one).code(), ClaimState.SCRUB_FAILED),
        one -> FileFault.words(of.apply(one)),
        one -> SPECIAL.containsKey(of.apply(one).code()) ? null : FileFault.reject(of.apply(one)));
    if (!store.hasQueued(batch)) {
      store.turnBatch(batch, BatchState.ABANDONED, "ALL_LEFT_OUT", at);
    }
  }

  private void giveBack(
      Collection<Turned> turned,
      String kind,
      Function<Turned, ClaimState> wanted,
      Function<Turned, String> why,
      Function<Turned, Reject> reject) {
    Instant now = clock.instant();
    events.moved(
        store.move(
            turned.stream()
                .filter(Turned::isNewest)
                .map(
                    one ->
                        step(
                            one.sent(),
                            one.sent().from().afterFailedTry(wanted.apply(one)),
                            kind,
                            Map.of("reason", why.apply(one)),
                            why.apply(one),
                            reject.apply(one)))
                .toList(),
            Set.of(ClaimState.QUEUED),
            now),
        now);
  }

  private static Step step(
      Try one, ClaimState to, String kind, Map<String, String> detail, String why, Reject reject) {
    Task task = why == null ? null : one.failed();
    return new Step(
        one.claim(), to, kind, one.submission(), detail, task, task == null ? null : why, reject);
  }

  @Audited(AuditAction.CLAIM_TASK_CLOSED)
  @Transactional
  public void closeTask(UUID claim, String ifMatch, String note) {
    Head known = store.find(claim).orElseThrow(Problems::notFound);
    EntityTags.require(ifMatch, known.version());
    new Faults().text(note, "#/note", 1, 200).raise();
    if (!store.closeTask(claim, known.version(), note, clock.instant())) {
      throw Problems.refusal(
          HttpStatus.CONFLICT, "no-task", "Nothing waits for a person on this claim.");
    }
    audit.note(AuditSubject.CLAIM, claim, known.practice()).with(AuditField.REASON, "given");
  }
}
