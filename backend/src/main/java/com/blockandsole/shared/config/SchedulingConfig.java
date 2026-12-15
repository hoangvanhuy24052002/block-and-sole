package com.blockandsole.shared.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Background jobs: email outbox now; reservation expiry and release opening in later phases. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
