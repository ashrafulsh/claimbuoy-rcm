package io.claimbuoy.insight.config;

import io.claimbuoy.platform.slice.SliceMessages;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

@Configuration(proxyBeanMethods = false)
@Import(SliceMessages.class)
class SliceConfiguration {}
