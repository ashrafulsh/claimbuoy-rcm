package io.claimbuoy.billing;

import io.claimbuoy.testkit.OpenApiContract;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

@ActiveProfiles("slice")
@ContextConfiguration(initializers = BillingServices.class)
class OpenApiIT extends OpenApiContract {}
