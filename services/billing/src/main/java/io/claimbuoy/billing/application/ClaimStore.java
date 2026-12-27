package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.claim.ClaimState;
import io.claimbuoy.billing.domain.claim.Deadline;
import io.claimbuoy.billing.domain.claim.RejectStage;
import io.claimbuoy.billing.domain.claim.SubmissionState;
import io.claimbuoy.billing.domain.pricing.PriceStep;
import io.claimbuoy.billing.domain.pricing.PricedLine;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface ClaimStore {

  enum View {
    ALL,
    TO_FIX,
    READY,
    ON_THE_WAY,
    REJECTED,
    NO_ANSWER,
    FILING_NEAR,
    NEEDS_PERSON
  }

  enum Task {
    CORRECTION_FAILED,
    VOID_FAILED,
    NEW_CLAIM_FAILED,
    ARRIVED_LATE,
    ANSWER_CONFLICT,
    TWO_LIVE_CLAIMS,
    UNKNOWN_CATEGORY,
    NO_FILE_ANSWER,
    NO_CLAIM_ANSWER,
    NOT_FOUND_AT_PAYER,
    REMITTANCE_MISSING
  }

  enum BatchState {
    QUEUED,
    UNKNOWN,
    HELD,
    REFUSED,
    SENT,
    ABANDONED
  }

  record NewClaim(
      Encounter visit,
      UUID coverage,
      UUID payer,
      Long expectedCents,
      List<PricedLine> prices,
      Deadline deadline) {
    public NewClaim {
      prices = List.copyOf(prices);
    }
  }

  record Added(UUID id, List<UUID> lines) {
    public Added {
      lines = List.copyOf(lines);
    }
  }

  record Head(
      UUID id,
      UUID practice,
      UUID payer,
      LocalDate serviceDate,
      ClaimState state,
      String payerNumber,
      boolean isTimed,
      int version) {}

  record Reject(RejectStage stage, List<String> codes, String reason) {
    public Reject {
      codes = List.copyOf(codes);
    }
  }

  record Step(
      UUID claim,
      ClaimState to,
      String kind,
      UUID submission,
      Map<String, String> detail,
      Task task,
      String taskReason,
      Reject reject) {

    static Step to(UUID claim, ClaimState to, String kind) {
      return new Step(claim, to, kind, null, Map.of(), null, null, null);
    }
  }

  record Moved(
      UUID claim, UUID practice, UUID encounter, UUID payer, ClaimState from, ClaimState to) {}

  record Prepared(UUID coverage, ClaimContent content) {}

  record NewSubmission(
      UUID id,
      UUID batch,
      UUID claim,
      String pcn,
      String frequency,
      String payerNumber,
      ClaimState from,
      Prepared prepared) {}

  record Try(
      UUID submission,
      UUID claim,
      UUID practice,
      UUID batch,
      int seq,
      String pcn,
      String frequency,
      ClaimState from,
      Payer.Kind payerKind) {

    Task failed() {
      return !from.isDecided()
          ? null
          : switch (frequency) {
            case "7" -> Task.CORRECTION_FAILED;
            case "8" -> Task.VOID_FAILED;
            default -> Task.NEW_CLAIM_FAILED;
          };
    }
  }

  record Turned(Try sent, boolean isNewest, boolean hasErrors) {}

  record Omission(UUID submission, Integer line, String message, Map<String, String> inputs) {}

  record Filter(View view, UUID practice, UUID payer, String rejectCode) {}

  record RejectGroup(RejectStage stage, String code, String reason, int claims, long chargeCents) {}

  record Shown(
      UUID id,
      ClaimState state,
      Instant stateAt,
      LocalDate serviceDate,
      UUID encounter,
      UUID patient,
      String patientNumber,
      Patient.Name name,
      String payer,
      long chargeCents,
      Long expectedCents,
      LocalDate due,
      Deadline.State deadline,
      Task task,
      Reject reject) {}

  record Line(
      UUID id,
      UUID chargeLine,
      int no,
      String code,
      List<String> modifiers,
      int units,
      long chargeCents,
      Long expectedCents,
      PricedLine.NoPrice noPrice,
      List<PriceStep> steps) {

    public PricedLine price() {
      return new PricedLine(no, expectedCents, noPrice, steps);
    }
  }

  record Submission(
      UUID id,
      UUID batch,
      int seq,
      String pcn,
      String frequency,
      SubmissionState state,
      Instant at) {}

  record Entry(
      Instant at,
      String kind,
      ClaimState from,
      ClaimState to,
      UUID submission,
      Map<String, String> detail) {}

  record Limit(
      Deadline.Kind kind,
      LocalDate due,
      Deadline.State state,
      LocalDate metOn,
      Deadline.Basis basis) {}

  record Detail(
      Shown shown,
      UUID practice,
      UUID coverage,
      UUID payer,
      String payerNumber,
      Boolean isCleanFirstPass,
      String taskReason,
      int version,
      List<Line> lines,
      List<Submission> submissions,
      List<Entry> events,
      List<Limit> deadlines,
      boolean isChangedSince) {}

  record Batch(
      UUID id,
      UUID practice,
      UUID payer,
      String payerName,
      BatchState state,
      String code,
      Instant stateAt,
      int claims,
      Instant sentAt,
      Instant readableAt,
      Instant at,
      Map<SubmissionState, Integer> submissions) {

    public int count(SubmissionState state) {
      return submissions.getOrDefault(state, 0);
    }
  }

  record Dispatch(UUID practice, String submitter) {}

  record Leaving(
      UUID id,
      UUID claim,
      int seq,
      String pcn,
      String frequency,
      String payerNumber,
      ClaimContent content) {}

  record Due(
      UUID id,
      Deadline.Kind kind,
      LocalDate due,
      Deadline.State state,
      UUID claim,
      ClaimState claimState,
      LocalDate serviceDate,
      String payer,
      long chargeCents) {}

  Added add(NewClaim claim, Instant now);

  Optional<Head> ofEncounter(UUID encounter);

  Optional<Head> find(UUID claim);

  void checked(UUID claim, boolean isFirstPass);

  void add(UUID claim, Deadline deadline);

  List<UUID> holdSendable(Collection<UUID> claims);

  List<Moved> move(Collection<Step> steps, Set<ClaimState> from, Instant now);

  void cancelDeadlines(UUID claim);

  List<UUID> ready(UUID practice, UUID payer, int most);

  Map<UUID, UUID> addBatches(UUID practice, Map<UUID, Integer> claimsOfPayers);

  Map<UUID, Prepared> prepare(Collection<UUID> claims);

  Set<UUID> submit(List<NewSubmission> submissions);

  void holdVisits(UUID batch);

  boolean turnBatch(UUID batch, BatchState to, String code, Instant at);

  boolean hasQueued(UUID batch);

  Optional<Instant> oldestQueued();

  List<Turned> turn(UUID batch, Collection<UUID> submissions, SubmissionState to);

  void omitted(List<Omission> omissions, Instant now);

  void arrivedLate(UUID batch, String reason, Instant now);

  boolean closeTask(UUID claim, int version, String note, Instant now);

  Optional<Detail> detail(UUID claim);

  List<Shown> page(Filter filter, EncounterStore.Place after, int most, Instant now);

  List<RejectGroup> rejectGroups(UUID practice, UUID payer, int most);

  List<Batch> batches(Collection<UUID> ids);

  Optional<Dispatch> dispatch(UUID batch);

  List<Leaving> leaving(UUID batch, UUID after, int most);

  List<Due> deadlines(
      UUID practice, Deadline.State state, LocalDate before, EncounterStore.Place after, int most);

  int missDeadlines(Instant now);

  boolean isCoverageOut(UUID coverage);

  boolean isCoverageClaimed(UUID coverage);
}
