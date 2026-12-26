package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.ChargeNote;
import io.claimbuoy.billing.domain.CodeRow;
import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.claim.CategoryRole;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface CodeSetStore {

  record Found(String code, String description) {}

  record Listed(String code, String description, Days effective) {}

  record Code(CodeSet.Kind kind, String code) {}

  record Meaning(String description, CategoryRole role) {}

  CodeSet add(CodeSet wanted);

  Optional<CodeSet> find(UUID id);

  Optional<CodeSet> inForce(CodeSet.Kind kind, LocalDate on);

  List<CodeSet> before(UUID last, int most);

  boolean beginLoad(UUID id, UUID load);

  void clear(CodeSet set, UUID load);

  List<BadRow> store(CodeSet set, UUID load, List<CodeRow> slice);

  List<BadRow> overlaps(CodeSet set);

  CodeSet endLoad(UUID id, UUID load, CodeSet.Status status, long rows, List<BadRow> bad);

  void abandonLoad(UUID id, UUID load);

  void removeAbandonedLoads();

  void lockKind(CodeSet.Kind kind);

  boolean wouldSplitAnother(CodeSet set);

  void giveWayTo(CodeSet set);

  Optional<CodeSet> activate(UUID id);

  Set<String> known(CodeSet.Kind kind, Map<String, LocalDate> codes);

  Map<String, String> described(CodeSet.Kind kind, Set<String> codes, LocalDate day);

  Map<Code, Meaning> meanings(Set<Code> codes, LocalDate day);

  List<ChargeNote.UnitLimit> unitLimits(Set<String> codes, LocalDate day);

  List<ChargeNote.Pair> pairs(Set<String> codes, LocalDate day);

  List<Listed> listed(UUID set, String code);

  List<Found> search(UUID set, String text, LocalDate on, int most);
}
