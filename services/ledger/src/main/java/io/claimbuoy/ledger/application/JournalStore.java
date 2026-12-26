package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.SourceType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface JournalStore {

  record Month(UUID practice, LocalDate first) {}

  record Dated(JournalEntry entry, LocalDate day) {

    public LocalDate askedDay() {
      return entry.day().equals(day) ? null : entry.day();
    }
  }

  record Posted(UUID id, boolean isNew) {}

  Map<Month, Boolean> holdMonths(Collection<Month> from);

  void openMonths(Collection<Month> months);

  List<Posted> addEntries(List<Dated> entries);

  void addLines(Map<UUID, JournalEntry> entries);

  void changeBalances(Collection<UUID> entries);

  Map<UUID, Posting> entriesOf(SourceType type, EntryKind kind, Collection<UUID> sources);

  void holdPractices(Collection<UUID> practices);

  Map<UUID, Set<EntryKind>> standing(Collection<UUID> encounters);

  record Posting(UUID id, JournalEntry entry) {}
}
