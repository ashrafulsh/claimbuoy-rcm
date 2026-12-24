package io.claimbuoy.insight;

import io.claimbuoy.testkit.HealthContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = InsightServices.class)
class HealthIT extends HealthContract {}
