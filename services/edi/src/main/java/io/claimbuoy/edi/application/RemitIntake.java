package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.RemitCheck.Original;
import io.claimbuoy.edi.application.RemitStore.Decision;
import io.claimbuoy.edi.application.RemitStore.Ended;
import io.claimbuoy.edi.application.RemitStore.Finding;
import io.claimbuoy.edi.application.RemitStore.NewClaim;
import io.claimbuoy.edi.domain.FileId;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.edi.domain.RemitIssue;
import io.claimbuoy.edi.domain.RemitIssue.Code;
import io.claimbuoy.edi.domain.RemitIssue.Level;
import io.claimbuoy.edi.domain.Remittance;
import io.claimbuoy.edi.domain.Remittance.State;
import io.claimbuoy.edi.domain.RemittanceClaim;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "the state of the remittance is the record")
public class RemitIntake {

  public static final int CHUNK = 500;

  private static final String QUEUE = "cb.edi.read-remittance";
  private static final String TOPIC = "cb.edi.remittance.v1";

  private record ReadRemittance(UUID rawFileId) {}

  private record ReleaseRemittance(UUID remittanceId) {}

  private record Received(
      UUID remittanceId,
      UUID practiceId,
      UUID payerId,
      String trace,
      LocalDate paymentDate,
      String method,
      long totalCents,
      int claimCount,
      List<Remittance.ProviderAdjustment> providerAdjustments) {}

  private record Completed(UUID remittanceId, UUID practiceId, int claimCount) {}

  private record Key(UUID payer, String payee, String trace) {}

  private final RemitStore store;
  private final FileStore files;
  private final Outbox outbox;
  private final FileMetrics metrics;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public RemitIntake(
      RemitStore store,
      FileStore files,
      Outbox outbox,
      FileMetrics metrics,
      TransactionTemplate transaction,
      Clock clock) {
    this.store = store;
    this.files = files;
    this.outbox = outbox;
    this.metrics = metrics;
    this.transaction = transaction;
    this.clock = clock;
  }

  void arrived(UUID file, Reading reading) {
    boolean pays =
        reading.interchanges().stream()
            .flatMap(one -> one.sets().stream())
            .anyMatch(set -> set.accepted() && set.type().equals("835"));
    if (pays) {
      outbox.enqueue(
          List.of(new Message(QUEUE, "ReadRemittance", file, null, new ReadRemittance(file))));
    }
  }

  public RemitItems open(UUID id) {
    return transaction.execute(
        status -> {
          RawFile file = files.find(id).orElseThrow();
          return new RemitItems(
              new StoredContent(files, transaction, id, file.size(), file.sha256()),
              store.sets(id));
        });
  }

  public void keep(UUID file, List<RemitItem> items) {
    List<RemitItem.Start> started = of(items, RemitItem.Start.class);
    if (!started.isEmpty()) {
      store.start(file, started);
    }
    Instant now = clock.instant();
    List<NewClaim> claims =
        of(items, RemitItem.Claim.class).stream()
            .map(
                item ->
                    new NewClaim(
                        FileId.at(now), item, item.issues().stream().anyMatch(RemitIssue::holds)))
            .toList();
    List<RemitItem.Entries> entries = of(items, RemitItem.Entries.class);
    if (!claims.isEmpty() || !entries.isEmpty()) {
      store.add(file, claims, entries);
    }
    Set<UUID> excused = excused(claims);
    List<Finding> findings = findings(claims, excused);
    List<Integer> places =
        of(items, RemitItem.End.class).stream().map(RemitItem.End::place).toList();
    if (!places.isEmpty()) {
      findings.addAll(settle(State.READING, file, places));
    }
    if (!findings.isEmpty()) {
      store.note(file, findings);
    }
  }

  private static <T extends RemitItem> List<T> of(List<RemitItem> items, Class<T> kind) {
    return items.stream().filter(kind::isInstance).map(kind::cast).toList();
  }

  private Set<UUID> excused(List<NewClaim> claims) {
    Map<UUID, NewClaim> reversals = new HashMap<>();
    claims.stream()
        .filter(one -> RemitCheck.mayOmitThePatientPart(one.item().claim(), one.item().issues()))
        .forEach(one -> reversals.put(one.id(), one));
    if (reversals.isEmpty()) {
      return Set.of();
    }
    Set<UUID> excused = new HashSet<>();
    for (Original original : store.originals(List.copyOf(reversals.keySet()))) {
      if (RemitCheck.omitsThePatientPart(
          reversals.get(original.reversal()).item().claim(), original)) {
        excused.add(original.reversal());
      }
    }
    if (!excused.isEmpty()) {
      store.letGo(List.copyOf(excused));
    }
    return excused;
  }

  private static List<Finding> findings(List<NewClaim> claims, Set<UUID> excused) {
    List<Finding> findings = new ArrayList<>();
    for (NewClaim one : claims) {
      int place = one.item().place();
      if (excused.contains(one.id())) {
        findings.add(
            new Finding(
                place,
                one.id(),
                new RemitIssue(Level.CLAIM, null, Code.REVERSAL_PR_OMITTED, null, null)));
      }
      one.item().issues().stream()
          .filter(issue -> !issue.holds() || !excused.contains(one.id()))
          .forEach(issue -> findings.add(new Finding(place, one.id(), issue)));
    }
    return findings;
  }

  List<Finding> settle(State from, UUID file, List<Integer> places) {
    List<Finding> findings = new ArrayList<>();
    List<Decision> decisions = new ArrayList<>();
    Map<Key, UUID> known = new HashMap<>();
    for (Ended one : store.summed(store.ended(file, places))) {
      Remittance remittance = one.remittance();
      List<RemitIssue> issues = issues(one);
      Key key = new Key(remittance.payerId(), remittance.payeeNpi(), remittance.trace());
      UUID twin =
          one.twin() != null || remittance.payerId() == null
              ? one.twin()
              : known.putIfAbsent(key, remittance.id());
      State state =
          !issues.isEmpty() ? State.HELD : twin != null ? State.DUPLICATE_SUSPECT : State.CHECKED;
      decisions.add(
          new Decision(
              remittance.id(),
              one.claimsCents(),
              one.providerCents(),
              one.claims(),
              one.held(),
              state,
              issues.isEmpty() ? null : issues.getFirst().code(),
              twin));
      issues.forEach(issue -> findings.add(new Finding(remittance.place(), null, issue)));
    }
    store.decide(from, decisions, clock.instant());
    release(
        decisions.stream()
            .filter(decision -> decision.state() == State.CHECKED)
            .map(Decision::id)
            .toList());
    return findings;
  }

  private static List<RemitIssue> issues(Ended one) {
    Remittance remittance = one.remittance();
    List<RemitIssue> issues =
        new ArrayList<>(
            RemitCheck.total(
                remittance.totalCents(),
                one.claimsCents(),
                one.providerCents(),
                one.providerEntries()));
    if (remittance.practiceId() == null) {
      issues.add(new RemitIssue(Level.REMITTANCE, null, Code.PAYEE_UNKNOWN, null, null));
    }
    if (remittance.payerId() == null) {
      issues.add(new RemitIssue(Level.REMITTANCE, null, Code.PAYER_UNKNOWN, null, null));
    }
    return issues;
  }

  void release(List<UUID> remittances) {
    outbox.enqueue(
        remittances.stream()
            .map(id -> new Message(QUEUE, "ReleaseRemittance", id, null, new ReleaseRemittance(id)))
            .toList());
  }

  public void release(UUID id) {
    while (Boolean.TRUE.equals(transaction.execute(status -> releaseSome(id)))) {}
  }

  private boolean releaseSome(UUID id) {
    Remittance remittance =
        store.lock(id).filter(found -> found.state() == State.CHECKED).orElse(null);
    if (remittance == null) {
      return false;
    }
    List<RemittanceClaim> claims = store.claims(id, remittance.releasePosition(), CHUNK);
    boolean isDone = claims.size() < CHUNK;
    List<Message> messages = new ArrayList<>();
    if (remittance.releasePosition() == 0) {
      messages.add(message("RemittanceReceived", remittance, received(remittance)));
    }
    claims.forEach(claim -> messages.add(message("RemittanceClaimReceived", remittance, claim)));
    if (isDone) {
      messages.add(
          message(
              "RemittanceCompleted",
              remittance,
              new Completed(id, remittance.practiceId(), remittance.claimCount())));
    }
    outbox.publish(messages);
    store.released(
        id,
        claims.isEmpty() ? remittance.releasePosition() : claims.getLast().position(),
        isDone,
        clock.instant());
    metrics.released(claims.size(), claims.stream().filter(RemittanceClaim::held).count());
    return !isDone;
  }

  private Received received(Remittance remittance) {
    return new Received(
        remittance.id(),
        remittance.practiceId(),
        remittance.payerId(),
        remittance.trace(),
        remittance.paymentDate(),
        remittance.method(),
        remittance.totalCents(),
        remittance.claimCount(),
        store.providerAdjustments(remittance.id(), RemitCheck.MOST_PROVIDER_ENTRIES));
  }

  private static Message message(String type, Remittance remittance, Object payload) {
    return new Message(TOPIC, type, remittance.id(), remittance.practiceId(), payload);
  }
}
