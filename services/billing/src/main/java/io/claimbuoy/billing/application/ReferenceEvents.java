package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.AdjustmentRole.Mapping;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.PayerRule;
import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.billing.domain.Tenant;
import java.util.List;

public interface ReferenceEvents {

  void changed(Tenant tenant);

  void changed(Practice practice);

  void changed(Payer payer, List<PayerRule> rules);

  void changed(Mapping mapping);
}
