package io.claimbuoy.payersim.application;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface DebtStore {

  record Debt(String payer, String npi, String reason, String reference, long cents) {}

  record Announced(UUID id, Debt debt) {}

  void announce(String partner, UUID answer, List<Debt> debts);

  List<Announced> announced(String partner);

  void collected(Collection<UUID> debts);
}
