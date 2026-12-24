package io.claimbuoy.insight;

import io.claimbuoy.testkit.TenantIsolation;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = InsightServices.class)
class TenantIsolationIT extends TenantIsolation {}
