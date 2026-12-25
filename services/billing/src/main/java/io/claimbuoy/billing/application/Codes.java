package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.CodeSetStore.Found;
import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Faults;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

@NotAudited(because = "it only reads")
public class Codes {

  private static final int MOST = 20;

  private final CodeSetStore store;
  private final CodeCache cache;
  private final Clock clock;
  private final TransactionOperations transaction;

  public Codes(
      CodeSetStore store, CodeCache cache, Clock clock, TransactionOperations transaction) {
    this.store = store;
    this.cache = cache;
    this.clock = clock;
    this.transaction = transaction;
  }

  public Optional<Found> find(CodeSet.Kind kind, String code, LocalDate on) {
    LocalDate day = day(on);
    CodeSet set = transaction.execute(status -> inForce(kind, day).orElse(null));
    if (set == null) {
      return Optional.empty();
    }
    return cache
        .of(set, code, () -> transaction.execute(status -> store.listed(set.id(), code)))
        .stream()
        .filter(listed -> listed.effective().contains(day))
        .findFirst()
        .map(listed -> new Found(listed.code(), listed.description()));
  }

  public Set<String> known(CodeSet.Kind kind, Map<String, LocalDate> codes) {
    return transaction.execute(status -> store.known(kind, codes));
  }

  @Transactional(readOnly = true)
  public List<Found> search(CodeSet.Kind kind, String text, LocalDate on) {
    new Faults().search(text, "#/q", 60).raise();
    LocalDate day = day(on);
    CodeSet set = inForce(kind, day).orElse(null);
    return set == null ? List.of() : store.search(set.id(), text, day, MOST);
  }

  private Optional<CodeSet> inForce(CodeSet.Kind kind, LocalDate day) {
    return kind.isListOfCodes() ? store.inForce(kind, day) : Optional.empty();
  }

  private LocalDate day(LocalDate on) {
    return on == null ? LocalDate.now(clock) : on;
  }
}
