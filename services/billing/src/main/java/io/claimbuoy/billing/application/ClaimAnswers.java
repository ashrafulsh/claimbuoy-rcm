package io.claimbuoy.billing.application;

import static java.util.stream.Collectors.joining;

import io.claimbuoy.billing.application.ClaimAnswerStore.Held;
import io.claimbuoy.billing.application.ClaimAnswerStore.Outcome;
import io.claimbuoy.billing.application.ClaimStore.Moved;
import io.claimbuoy.billing.application.ClaimStore.Reject;
import io.claimbuoy.billing.application.ClaimStore.Task;
import io.claimbuoy.billing.application.ClaimStore.Try;
import io.claimbuoy.billing.application.CodeSetStore.Code;
import io.claimbuoy.billing.application.CodeSetStore.Meaning;
import io.claimbuoy.billing.domain.CodeSet.Kind;
import io.claimbuoy.billing.domain.claim.Acknowledgement;
import io.claimbuoy.billing.domain.claim.CategoryRole;
import io.claimbuoy.billing.domain.claim.ClaimState;
import io.claimbuoy.billing.domain.claim.Deadline;
import io.claimbuoy.billing.domain.claim.RejectStage;
import io.claimbuoy.billing.domain.claim.Standing;
import io.claimbuoy.billing.domain.claim.SubmissionState;
import io.claimbuoy.platform.audit.NotAudited;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.transaction.annotation.Transactional;

@NotAudited(because = "it repeats what the exchange says")
public class ClaimAnswers {

  public record Status(String category, String status, String entity) {

    private Code group() {
      return new Code(Kind.CLAIM_STATUS_CATEGORY, category);
    }

    private Code detail() {
      return new Code(Kind.CLAIM_STATUS, status);
    }

    private String key() {
      return Stream.of(category, status, entity)
          .filter(one -> !one.isEmpty())
          .collect(joining(":"));
    }
  }

  public record Said(
      UUID claim, UUID submission, String payerNumber, LocalDate date, List<Status> statuses) {
    public Said {
      statuses = List.copyOf(statuses);
    }
  }

  private record Doubt(Task task, String reason) {}

  private record Answer(
      SubmissionState says,
      String words,
      Reject reject,
      Doubt doubt,
      String payerNumber,
      LocalDate date) {}

  private static final int CHUNK = 500;
  private static final int MOST_CODES = 20;
  private static final int LONGEST_REASON = 500;
  private static final int LONGEST_TASK = 200;
  private static final int SHARE_OF_A_BATCH = 5;
  private static final int SMALLEST_BATCH = 20;

  private final ClaimAnswerStore store;
  private final CodeSetStore codes;
  private final ClaimEvents events;
  private final MeterRegistry metrics;
  private final Clock clock;

  public ClaimAnswers(
      ClaimAnswerStore store,
      CodeSetStore codes,
      ClaimEvents events,
      MeterRegistry metrics,
      Clock clock) {
    this.store = store;
    this.codes = codes;
    this.events = events;
    this.metrics = metrics;
    this.clock = clock;
  }

  @Transactional
  public void readable(UUID batch, Instant at) {
    store.readable(batch, at);
  }

  @Transactional
  public void rejected(UUID batch, RejectStage stage, String code, List<String> issues) {
    List<String> why =
        issues.isEmpty() ? List.of(code) : issues.stream().limit(MOST_CODES).toList();
    String words =
        cut(
            (stage == RejectStage.ENVELOPE
                    ? "The clearinghouse refused the envelope of the file: "
                    : "The clearinghouse could not read the file: ")
                + String.join(", ", why),
            LONGEST_REASON);
    Answer answer =
        new Answer(
            SubmissionState.REJECTED, words, new Reject(stage, why, words), null, null, null);
    List<UUID> all = store.submissions(batch);
    for (int from = 0; from < all.size(); from += CHUNK) {
      Map<UUID, Answer> answers = new HashMap<>();
      all.subList(from, Math.min(from + CHUNK, all.size()))
          .forEach(one -> answers.put(one, answer));
      settle(answers);
    }
  }

  @Transactional
  public void acknowledged(List<Said> all) {
    List<Said> left = all;
    while (!left.isEmpty()) {
      Map<UUID, Said> now = new LinkedHashMap<>();
      List<Said> later = new ArrayList<>();
      for (Said one : left) {
        if (now.size() == CHUNK || now.putIfAbsent(one.claim(), one) != null) {
          later.add(one);
        }
      }
      settle(understood(now.values()));
      left = later;
    }
  }

  private Map<UUID, Answer> understood(Collection<Said> said) {
    Set<Code> asked = new HashSet<>();
    said.stream()
        .flatMap(one -> one.statuses().stream())
        .forEach(
            one -> {
              asked.add(one.group());
              asked.add(one.detail());
            });
    Map<Code, Meaning> meanings =
        codes.meanings(asked, LocalDate.ofInstant(clock.instant(), clock.getZone()));
    Map<String, CategoryRole> roles = new HashMap<>();
    meanings.forEach(
        (code, meaning) -> {
          if (meaning.role() != null) {
            roles.put(code.code(), meaning.role());
          }
        });
    Map<UUID, Answer> answers = new HashMap<>();
    said.forEach(one -> answers.put(one.submission(), understood(one, meanings, roles)));
    return answers;
  }

  private static Answer understood(
      Said said, Map<Code, Meaning> meanings, Map<String, CategoryRole> roles) {
    Acknowledgement heard =
        Acknowledgement.of(
            said.statuses().stream().map(Status::category).toList(),
            roles,
            said.payerNumber() != null);
    Reject reject = null;
    if (heard.says() == SubmissionState.REJECTED) {
      List<Status> bad =
          said.statuses().stream()
              .filter(one -> roles.get(one.category()) == CategoryRole.REJECTED)
              .limit(MOST_CODES)
              .toList();
      reject =
          new Reject(
              RejectStage.FRONT_DOOR, bad.stream().map(Status::key).toList(), words(bad, meanings));
    }
    return new Answer(
        heard.says(),
        words(said.statuses(), meanings),
        reject,
        doubt(heard),
        heard.says() == SubmissionState.ACCEPTED_BY_PAYER ? said.payerNumber() : null,
        said.date());
  }

  private static Doubt doubt(Acknowledgement heard) {
    if (heard.contradictsItself()) {
      return new Doubt(
          Task.ANSWER_CONFLICT,
          "One answer both accepts and rejects this claim. It counts as rejected. Ask the clearinghouse.");
    }
    return heard.unknown().isEmpty()
        ? null
        : new Doubt(
            Task.UNKNOWN_CATEGORY,
            cut(
                "No list of status groups has a meaning for "
                    + String.join(", ", heard.unknown())
                    + ". Read the answer and add the code.",
                LONGEST_TASK));
  }

  private static String words(List<Status> statuses, Map<Code, Meaning> meanings) {
    String words =
        statuses.stream()
            .limit(MOST_CODES)
            .map(
                one ->
                    Stream.of(one.group(), one.detail())
                        .filter(code -> !code.code().isEmpty())
                        .map(code -> described(code, meanings))
                        .collect(joining(": ")))
            .distinct()
            .collect(joining("; "));
    return words.isEmpty() ? "The answer names no status." : cut(words, LONGEST_REASON);
  }

  private static String described(Code code, Map<Code, Meaning> meanings) {
    Meaning known = meanings.get(code);
    return known == null ? code.code() : known.description() + " (" + code.code() + ")";
  }

  private static String cut(String text, int most) {
    return text.length() > most ? text.substring(0, most - 1) + "…" : text;
  }

  private void settle(Map<UUID, Answer> answers) {
    Instant now = clock.instant();
    store.hold(answers.keySet());
    List<Outcome> outcomes = new ArrayList<>();
    List<Moved> moved = new ArrayList<>();
    List<Try> arrived = new ArrayList<>();
    Map<UUID, Integer> rejected = new HashMap<>();
    for (Held held : store.held(answers.keySet(), now)) {
      Answer answer = answers.get(held.sent().submission());
      Standing before = held.standing();
      Standing after = before.after(answer.says());
      outcomes.add(outcome(held, answer, after));
      if (after.claim() != before.claim()) {
        moved.add(
            new Moved(
                held.sent().claim(),
                held.sent().practice(),
                held.encounter(),
                held.payer(),
                before.claim(),
                after.claim()));
      }
      if (before.submission() == SubmissionState.QUEUED
          && after.submission() != SubmissionState.QUEUED) {
        arrived.add(held.sent());
      }
      if (after.submission() == SubmissionState.REJECTED
          && before.submission() != SubmissionState.REJECTED) {
        rejected.merge(held.sent().batch(), 1, Integer::sum);
        metrics.counter("cb.claims.rejected", "stage", answer.reject().stage().name()).increment();
      }
    }
    if (outcomes.isEmpty()) {
      return;
    }
    if (!arrived.isEmpty()) {
      store.arrived(arrived.stream().map(Try::submission).toList());
    }
    store.apply(outcomes, now);
    events.moved(moved, now);
    events.submitted(arrived, now);
    Submissions.count(metrics, arrived);
    if (!rejected.isEmpty()) {
      metrics
          .counter("cb.claim.batches.rejected")
          .increment(store.batchesPassing(rejected, SMALLEST_BATCH, SHARE_OF_A_BATCH));
    }
  }

  private static Outcome outcome(Held held, Answer answer, Standing after) {
    Standing before = held.standing();
    boolean isNew = after.submission() != before.submission();
    boolean isMet = isNew && after.submission() == SubmissionState.ACCEPTED_BY_PAYER;
    boolean isRejected =
        isNew && after.isRejected() && after.submission() == SubmissionState.REJECTED;
    Doubt doubt = doubt(held, answer, isRejected);
    return new Outcome(
        held.sent().submission(),
        held.sent().claim(),
        after.submission(),
        after.claim(),
        kind(answer.says()),
        Map.of("reason", answer.words()),
        doubt == null ? null : doubt.task(),
        doubt == null ? null : doubt.reason(),
        isRejected ? answer.reject() : null,
        before.isRejected() && !after.isRejected(),
        isMet && (after.claim() == ClaimState.ACCEPTED_BY_PAYER || held.payerNumber() == null)
            ? answer.payerNumber()
            : null,
        isMet
            ? held.sent().frequency().equals("1")
                ? Deadline.Kind.FILING_ORIGINAL
                : Deadline.Kind.FILING_CORRECTED
            : null,
        isMet ? Deadline.metOn(answer.date(), held.sentOn(), held.today()) : null);
  }

  private static String kind(SubmissionState says) {
    return switch (says) {
      case ACCEPTED, ACCEPTED_BY_PAYER -> "ANSWER_ACCEPTED";
      case REJECTED -> "ANSWER_REJECTED";
      default -> "ANSWER_NOTED";
    };
  }

  private static Doubt doubt(Held held, Answer answer, boolean isRejected) {
    return switch (held.standing().doubtAbout(answer.says())) {
      case TWO_LIVE_CLAIMS ->
          new Doubt(
              Task.TWO_LIVE_CLAIMS,
              "The payer took a try that was rejected before, and a later one is out too. The payer may have this claim twice.");
      case ANSWER_CONFLICT ->
          new Doubt(
              Task.ANSWER_CONFLICT,
              "A reject came after the payer had taken this claim. The claim still counts as taken. Ask the payer.");
      case ARRIVED_LATE ->
          new Doubt(
              Task.ARRIVED_LATE,
              "An answer came for a try that was marked as not sent. The payer may have this claim twice.");
      case NONE -> {
        Task failed = isRejected ? held.sent().failed() : null;
        yield failed == null
            ? answer.doubt()
            : new Doubt(failed, cut(answer.words(), LONGEST_TASK));
      }
    };
  }
}
