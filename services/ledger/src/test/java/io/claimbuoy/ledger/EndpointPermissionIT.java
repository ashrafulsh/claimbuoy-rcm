package io.claimbuoy.ledger;

import io.claimbuoy.testkit.EndpointRefusals;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LedgerServices.class)
class EndpointPermissionIT extends EndpointRefusals {}
