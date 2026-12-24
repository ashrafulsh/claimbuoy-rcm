package io.claimbuoy.billing;

import io.claimbuoy.testkit.HealthContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = BillingServices.class)
class HealthIT extends HealthContract {}
