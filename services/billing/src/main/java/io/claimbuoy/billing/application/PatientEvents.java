package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Patient;
import java.util.List;

public interface PatientEvents {

  void changed(Patient patient);

  void changed(List<Coverage> coverages);
}
