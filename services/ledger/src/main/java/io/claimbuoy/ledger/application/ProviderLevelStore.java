package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ProviderLevelStore {

  enum EntryState {
    OPEN,
    REVIEW,
    DONE
  }

  record Sorted(UUID id, UUID entry, String reference, EntryState state) {}

  record Carried(UUID id, String trace, long cents) {}

  void sort(Payment payment, List<Sorted> entries);

  void lookAtTakebacks(Payment payment, UUID subject);

  void carry(Payment payment, List<ProviderEntry> entries);

  List<Carried> holdCarried(Payment payment, int most);

  void carriedBack(UUID remittance, Collection<UUID> carried);

  void lookAtCarried(Duration patience);

  List<UUID> parked(int most);

  List<ProviderEntry> holdParked(UUID remittance, int most);

  void moved(UUID remittance, Collection<UUID> entries);

  long inReview();
}
