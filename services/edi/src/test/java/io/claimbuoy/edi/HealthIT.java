package io.claimbuoy.edi;

import io.claimbuoy.testkit.HealthContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = EdiServices.class)
class HealthIT extends HealthContract {}
