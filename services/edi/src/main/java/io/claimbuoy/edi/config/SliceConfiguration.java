package io.claimbuoy.edi.config;

import io.claimbuoy.platform.slice.SliceMessages;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("slice")
@Import(SliceMessages.class)
class SliceConfiguration {}
