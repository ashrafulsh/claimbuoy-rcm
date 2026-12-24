package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.billing.domain.Tenant;

public interface ReferenceEvents {

  void changed(Tenant tenant);

  void changed(Practice practice);
}
