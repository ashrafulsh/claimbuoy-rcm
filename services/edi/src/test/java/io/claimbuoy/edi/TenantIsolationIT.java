package io.claimbuoy.edi;

import io.claimbuoy.testkit.TenantIsolation;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = EdiServices.class)
class TenantIsolationIT extends TenantIsolation {}
