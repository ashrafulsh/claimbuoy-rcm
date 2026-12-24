package io.claimbuoy.ledger;

import io.claimbuoy.testkit.TenantIsolation;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LedgerServices.class)
class TenantIsolationIT extends TenantIsolation {}
