package io.claimbuoy.insight;

import io.claimbuoy.testkit.EndpointRefusals;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = InsightServices.class)
class EndpointPermissionIT extends EndpointRefusals {}
