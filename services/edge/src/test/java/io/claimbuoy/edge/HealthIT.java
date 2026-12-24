package io.claimbuoy.edge;

import io.claimbuoy.testkit.HealthContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = EdgeServices.class)
class HealthIT extends HealthContract {}
