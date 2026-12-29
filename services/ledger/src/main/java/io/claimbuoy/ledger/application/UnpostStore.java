package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.PostingStore.ClaimState;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface UnpostStore {

  record Row(
      UUID id,
      Payment payment,
      int attempt,
      ClaimState state,
      UUID claim,
      PaidClaim file,
      Map<Integer, UUID> lines,
      List<UUID> chargeLines,
      List<UUID> decidedLines,
      Long order,
      UUID reverses,
      UUID cancels) {
    public Row {
      lines = Map.copyOf(lines);
      chargeLines = List.copyOf(chargeLines);
      decidedLines = List.copyOf(decidedLines);
    }

    boolean isStanding() {
      return state == ClaimState.POSTED || state == ClaimState.NO_MONEY;
    }

    String seen() {
      return state + " " + attempt;
    }
  }

  record File(Payment payment, boolean hasDeposit, String seen) {}

  List<Row> rows(Collection<UUID> postings);

  List<Row> next(UUID remittance, int most);

  List<String> builtOnClaim(UUID posting);

  List<String> builtOnFile(UUID remittance);

  List<String> settledBy(UUID remittance);

  void parked(Row row, UUID entry);

  List<UUID> holdExceptions(UUID remittance);

  Optional<File> holdFile(UUID remittance);

  void begin(UUID remittance, String reason);

  Optional<String> holdBegun(UUID remittance);

  void undone(Collection<UUID> postings);

  void back(Collection<UUID> cancelled);

  void end(UUID remittance);
}
