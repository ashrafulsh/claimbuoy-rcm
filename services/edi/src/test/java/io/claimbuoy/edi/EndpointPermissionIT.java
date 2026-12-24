package io.claimbuoy.edi;

import io.claimbuoy.testkit.EndpointRefusals;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = EdiServices.class)
class EndpointPermissionIT extends EndpointRefusals {}
