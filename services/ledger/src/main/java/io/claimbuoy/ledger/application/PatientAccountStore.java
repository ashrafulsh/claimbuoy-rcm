package io.claimbuoy.ledger.application;

import java.util.List;

public interface PatientAccountStore {

  void keepNewest(List<PatientAccount> accounts);
}
