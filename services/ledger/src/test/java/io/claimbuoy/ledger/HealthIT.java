package io.claimbuoy.ledger;

import io.claimbuoy.testkit.HealthContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LedgerServices.class)
class HealthIT extends HealthContract {}
