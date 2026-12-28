package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.JournalReads.Place;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public interface DepositStore {

  enum State {
    OPEN,
    MATCHED
  }

  enum Problem {
    NO_PAYMENT,
    OTHER_AMOUNT,
    HAS_DEPOSIT,
    NOT_POSTED,
    CHOICE,
    TAKEN_BACK
  }

  record Kept(
      UUID id,
      UUID practice,
      LocalDate day,
      long cents,
      String reference,
      State state,
      int attempt,
      UUID entry,
      Problem problem,
      Paid paid) {}

  record Paid(UUID remittance, UUID payer, String payerName, String trace, LocalDate day) {}

  record Fresh(LocalDate day, long cents, String reference) {

    private static final int FIRST_YEAR = 1990;
    private static final long MOST_CENTS = 9_999_999_999L;
    private static final Pattern REFERENCE = Pattern.compile("(?=\\S)(?!.*\\s$)\\P{Cntrl}{1,50}");

    boolean hasDay(LocalDate today) {
      return day != null && day.getYear() >= FIRST_YEAR && !day.isAfter(today);
    }

    boolean hasCents() {
      return cents > 0 && cents <= MOST_CENTS;
    }

    boolean hasReference() {
      return reference != null && REFERENCE.matcher(reference).matches();
    }
  }

  record Pair(
      UUID deposit,
      int attempt,
      UUID practice,
      LocalDate day,
      long cents,
      UUID remittance,
      UUID payer) {}

  void hold();

  List<UUID> add(UUID practice, List<Fresh> deposits);

  List<Pair> pairs(int most);

  void match(Map<Pair, UUID> entries);

  void open(UUID id);

  Optional<Kept> find(UUID id);

  List<Kept> page(UUID practice, State state, Place after, int most);
}
