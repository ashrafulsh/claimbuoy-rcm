package io.claimbuoy.insight.config;

import io.claimbuoy.platform.reference.ReferenceConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

@Configuration(proxyBeanMethods = false)
@Import(ReferenceConfiguration.class)
class InsightConfiguration {}
