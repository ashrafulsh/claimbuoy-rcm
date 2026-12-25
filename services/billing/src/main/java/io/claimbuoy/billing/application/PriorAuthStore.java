package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.PriorAuth;
import io.claimbuoy.billing.domain.PriorAuth.Answer;
import io.claimbuoy.billing.domain.PriorAuth.Route;
import io.claimbuoy.billing.domain.PriorAuth.State;
import io.claimbuoy.billing.domain.PriorAuth.Trouble;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface PriorAuthStore {

  enum Tab {
    ALL,
    WAITING,
    LATE,
    ENDING,
    DENIED
  }

  record Filter(Tab tab, UUID practice, UUID patient) {}

  record Place(BigDecimal key, UUID id) {}

  record Shown(
      PriorAuth auth,
      String patientNumber,
      Patient.Name patient,
      String payerName,
      Patient.Name provider,
      LocalDate ends,
      BigDecimal key) {}

  record Said(
      Instant at,
      State state,
      String number,
      String reasonCode,
      Trouble trouble,
      boolean byAPerson,
      boolean counted) {}

  record Entered(Route route, State state) {}

  PriorAuth add(
      Coverage coverage,
      UUID provider,
      PriorAuth.Urgency urgency,
      Route route,
      List<PriorAuth.Asked> lines);

  Optional<PriorAuth> find(UUID id);

  List<PriorAuth> all(Set<UUID> ids);

  Optional<Shown> shown(UUID id);

  List<Shown> page(Filter filter, Place after, int most, Instant now);

  List<Said> answers(UUID id);

  Optional<PriorAuth> send(UUID id, Route route, Instant now, Instant due);

  Optional<PriorAuth> askAgain(UUID id, Instant askedBefore, int mostRounds, Instant now);

  List<PriorAuth> askSilentOnesAgain(Instant askedBefore, int mostRounds, int most, Instant now);

  List<Entered> giveUp(Instant askedBefore, int mostRounds, int most, Instant now);

  List<Entered> expire(Instant now);

  List<Entered> answer(Map<UUID, Answer> answers, Instant now);

  boolean cancel(UUID id, int version, Instant now);

  long late(Instant now);

  List<AuthNeed.Granted> granted(UUID coverage, String code);

  boolean reserve(UUID id, String code, int units, LocalDate on);

  boolean giveBack(UUID id, String code, int units);
}
