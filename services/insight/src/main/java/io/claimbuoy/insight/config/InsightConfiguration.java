package io.claimbuoy.insight.config;

import io.claimbuoy.platform.reference.PayerReferenceConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Import(PayerReferenceConfiguration.class)
class InsightConfiguration {}
