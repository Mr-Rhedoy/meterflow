package com.meterflow.shared;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Background jobs (queue worker, billing scheduler, dunning, webhooks). Disabled in tests, which drive time by hand. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "meterflow.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
