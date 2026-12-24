package io.claimbuoy.insight;

import io.claimbuoy.testkit.OpenApiContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = InsightServices.class)
class OpenApiIT extends OpenApiContract {}
