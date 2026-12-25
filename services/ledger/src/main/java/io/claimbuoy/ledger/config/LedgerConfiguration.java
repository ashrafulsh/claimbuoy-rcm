package io.claimbuoy.ledger.config;

import io.claimbuoy.platform.reference.PayerReferenceConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

@Configuration(proxyBeanMethods = false)
@Import(PayerReferenceConfiguration.class)
class LedgerConfiguration {}
