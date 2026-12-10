package com.meterflow.shared;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** All business time comes from this Clock so tests (and the demo UI) can move time. */
@Configuration
public class TimeConfig {

    @Bean
    AdjustableClock clock() {
        return new AdjustableClock();
    }
}
