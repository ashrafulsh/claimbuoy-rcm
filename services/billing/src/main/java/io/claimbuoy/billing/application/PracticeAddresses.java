package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Patient.Address;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Problems;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

public class PracticeAddresses {

  private final PracticeAddressStore store;
  private final PracticeStore practices;
  private final Audit audit;

  public PracticeAddresses(PracticeAddressStore store, PracticeStore practices, Audit audit) {
    this.store = store;
    this.practices = practices;
    this.audit = audit;
  }

  @Audited(AuditAction.PRACTICE_ADDRESS_CHANGED)
  @Transactional
  public Address change(UUID practice, Address wanted) {
    requirePractice(practice);
    Faults faults = new Faults().unless(wanted != null, "#", "Write the address.");
    faults.raise();
    PostalAddress.check(faults, wanted, "#").raise();
    store.keep(practice, wanted);
    audit.note(AuditSubject.PRACTICE, practice, practice);
    return wanted;
  }

  @Transactional(readOnly = true)
  public Optional<Address> of(UUID practice) {
    requirePractice(practice);
    return store.of(practice);
  }

  void requireComplete(UUID practice) {
    if (!store.isComplete(practice)) {
      throw Problems.refusal(
          HttpStatus.CONFLICT,
          "practice-incomplete",
          "A claim names the address and the tax id of the client. Write both in the setup first.");
    }
  }

  private void requirePractice(UUID practice) {
    practices.find(practice).orElseThrow(Problems::notFound);
  }
}
