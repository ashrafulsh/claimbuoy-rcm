package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.SubmissionContents.Leaving;
import io.claimbuoy.edi.domain.OutboundBatch;
import io.claimbuoy.edi.domain.OutboundBatch.State;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface OutboundStore {

  record Lease(UUID batch, UUID token, Instant until) {}

  record Filter(UUID practice, State state) {}

  void begin(UUID batch, UUID practice, UUID payer, Instant now);

  Optional<OutboundBatch> take(Lease lease, Instant now);

  boolean extend(Lease lease);

  void release(Lease lease);

  Set<UUID> fill(OutboundBatch batch, List<Leaving> claims, int from);

  void leaveOut(Collection<UUID> submissions);

  boolean prepared(Lease lease, UUID partner, UUID file, int claims, Instant now);

  boolean putting(Lease lease, State expected, int notReceived, Instant now);

  boolean settle(Lease lease, State expected, State to, String code, String answer, Instant now);

  boolean sendAgain(UUID batch, Instant now);

  boolean giveUp(OutboundBatch seen, String answer, Instant now);

  boolean arrivedLate(UUID batch, Instant now);

  List<OutboundBatch> holdStuck(Instant before, Instant now);

  List<OutboundBatch> doubtLost(Instant before, Instant now);

  List<OutboundBatch> dueQuestions(Instant now);

  long unknown();

  Optional<OutboundBatch> find(UUID batch);

  List<OutboundBatch> page(Filter filter, UUID last, int most);
}
