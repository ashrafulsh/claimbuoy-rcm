package io.claimbuoy.ledger;

import io.claimbuoy.testkit.OpenApiContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LedgerServices.class)
class OpenApiIT extends OpenApiContract {}
