package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.scrub.ScrubFacts;
import io.claimbuoy.billing.domain.scrub.ScrubFinding;
import io.claimbuoy.billing.domain.scrub.ScrubRule;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface ScrubStore {

  record Outcome(
      ScrubFacts facts,
      RuleSets.InForce rules,
      String subjectHash,
      String contentHash,
      Map<UUID, List<ScrubFinding>> findings,
      int micros,
      Instant at) {}

  record Kept(
      UUID id,
      String code,
      String name,
      ScrubRule.Severity severity,
      Integer lineNo,
      Map<String, Object> inputs,
      String message,
      String fix,
      ScrubRule.Target target,
      boolean isOverridden,
      String overrideReason) {}

  record Run(
      UUID id,
      UUID practice,
      UUID encounter,
      UUID patient,
      UUID ruleSet,
      int setNumber,
      boolean isFirstPass,
      boolean isLatest,
      Instant at,
      List<Kept> findings) {

    boolean hasErrors() {
      return findings.stream()
          .anyMatch(one -> one.severity() == ScrubRule.Severity.ERROR && !one.isOverridden());
    }
  }

  record Group(String code, String name, ScrubRule.Severity severity, long count) {}

  record Shown(
      UUID finding,
      UUID encounter,
      LocalDate serviceDate,
      Encounter.State state,
      UUID patientId,
      Patient.Name patient,
      String payer,
      ScrubRule.Severity severity,
      String message,
      String fix,
      ScrubRule.Target target) {}

  record Finding(
      UUID id,
      UUID practice,
      UUID encounter,
      String code,
      ScrubRule.Severity severity,
      boolean isOverridden,
      boolean isOfLatestRun) {}

  Optional<ScrubFacts> hold(UUID encounter);

  List<ScrubFacts> facts(List<UUID> encounters);

  List<UUID> latestFinal(int most);

  UUID save(Outcome outcome);

  Optional<Run> run(UUID id);

  Optional<Run> latest(UUID encounter);

  Optional<Finding> finding(UUID id);

  boolean override(UUID finding, String reason, Instant now);

  List<Group> groups(UUID practice);

  List<Shown> page(UUID practice, String code, EncounterStore.Place after, int most);
}
