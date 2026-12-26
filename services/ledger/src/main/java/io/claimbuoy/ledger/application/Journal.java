package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.JournalStore.Dated;
import io.claimbuoy.ledger.application.JournalStore.Month;
import io.claimbuoy.ledger.application.JournalStore.Posted;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.Period;
import io.claimbuoy.platform.audit.NotAudited;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class Journal {

  private final JournalStore store;
  private final MoneyEvents events;

  public Journal(JournalStore store, MoneyEvents events) {
    this.store = store;
    this.events = events;
  }

  @NotAudited(
      because =
          "The journal is its own trail: it keeps who posted what, and nothing in it can change.")
  @Transactional(propagation = Propagation.MANDATORY)
  public List<Posted> post(List<JournalEntry> entries) {
    if (entries.isEmpty()) {
      return List.of();
    }
    List<Dated> dated = dated(entries);
    List<Posted> posted = store.addEntries(dated);
    Map<UUID, Dated> fresh = new LinkedHashMap<>();
    for (int at = 0; at < dated.size(); at++) {
      if (posted.get(at).isNew()) {
        fresh.put(posted.get(at).id(), dated.get(at));
      }
    }
    if (!fresh.isEmpty()) {
      Map<UUID, JournalEntry> written = new LinkedHashMap<>();
      fresh.forEach((id, one) -> written.put(id, one.entry()));
      store.addLines(written);
      store.changeBalances(fresh.keySet());
      events.posted(fresh);
    }
    return posted;
  }

  private List<Dated> dated(List<JournalEntry> entries) {
    Set<Month> asked =
        entries.stream()
            .map(entry -> new Month(entry.practice(), Period.monthOf(entry.day())))
            .collect(Collectors.toSet());
    Map<Month, Boolean> known = store.holdMonths(asked);
    List<Dated> dated = dated(entries, known);
    Set<Month> missing = missing(dated, known);
    if (!missing.isEmpty()) {
      store.openMonths(missing);
      known = store.holdMonths(asked);
      dated = dated(entries, known);
      if (!missing(dated, known).isEmpty()) {
        throw new IllegalStateException("A month was closed while an entry was posted.");
      }
    }
    return dated;
  }

  private static List<Dated> dated(List<JournalEntry> entries, Map<Month, Boolean> known) {
    Map<UUID, Set<LocalDate>> closed =
        known.entrySet().stream()
            .filter(Map.Entry::getValue)
            .map(Map.Entry::getKey)
            .collect(
                Collectors.groupingBy(
                    Month::practice, Collectors.mapping(Month::first, Collectors.toSet())));
    return entries.stream()
        .map(
            entry ->
                new Dated(
                    entry,
                    Period.dayFor(entry.day(), closed.getOrDefault(entry.practice(), Set.of()))))
        .toList();
  }

  private static Set<Month> missing(List<Dated> dated, Map<Month, Boolean> known) {
    return dated.stream()
        .map(one -> new Month(one.entry().practice(), Period.monthOf(one.day())))
        .filter(month -> !known.containsKey(month))
        .collect(Collectors.toSet());
  }
}
