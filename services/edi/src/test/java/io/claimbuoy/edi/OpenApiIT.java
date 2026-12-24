package io.claimbuoy.edi;

import io.claimbuoy.testkit.OpenApiContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = EdiServices.class)
class OpenApiIT extends OpenApiContract {}
