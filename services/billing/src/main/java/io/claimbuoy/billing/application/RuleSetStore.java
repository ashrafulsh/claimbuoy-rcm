package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.scrub.ScrubRule;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RuleSetStore {

  enum State {
    DRAFT,
    PUBLISHED,
    RETIRED
  }

  record Head(
      UUID id,
      int number,
      State state,
      LocalDate effectiveFrom,
      String note,
      int rules,
      Instant publishedAt,
      String publishedBy,
      int version) {}

  record KeptRule(UUID id, ScrubRule.Wanted rule) {}

  record InUse(UUID id, int number) {}

  enum TestState {
    RUNNING,
    DONE,
    FAILED
  }

  record Tried(
      String code,
      ScrubRule.Severity severity,
      int total,
      int added,
      int lost,
      List<UUID> addedVisits,
      List<UUID> lostVisits) {
    public Tried {
      addedVisits = List.copyOf(addedVisits);
      lostVisits = List.copyOf(lostVisits);
    }
  }

  record TestRun(
      UUID id,
      UUID ruleSet,
      int setVersion,
      TestState state,
      int encounters,
      List<Tried> results,
      Instant requestedAt,
      Instant finishedAt) {
    public TestRun {
      results = List.copyOf(results);
    }
  }

  record Visit(UUID id, LocalDate day, String patientNumber) {}

  void lock();

  Optional<InUse> inUse(LocalDate day);

  void install(List<ScrubRule.Wanted> rules, LocalDate from, String note, Instant now);

  List<Head> page(Integer before, int most);

  Optional<Head> find(UUID id);

  List<KeptRule> rules(UUID set);

  Optional<UUID> draft();

  UUID copy(UUID from);

  boolean touch(UUID set, int version);

  void add(UUID set, ScrubRule.Wanted rule);

  void change(UUID set, UUID rule, ScrubRule.Wanted wanted);

  void remove(UUID set, UUID rule);

  UUID beginTest(UUID set, int version, Instant now);

  Optional<TestRun> test(UUID id);

  Optional<TestRun> newestTest(UUID set);

  void endTest(UUID id, TestState state, int encounters, List<Tried> results, Instant now);

  List<Visit> visits(List<UUID> ids);

  List<String> zones();

  void publish(UUID set, LocalDate from, String note, Instant now, LocalDate yesterday);
}
