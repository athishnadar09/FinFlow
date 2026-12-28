package com.finflow.common.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides a shared UTC {@link Clock} bean so services avoid calling {@code Instant.now()} directly.
 * This keeps timestamps consistent across servers and makes time deterministic in unit tests.
 */
@Configuration
public class TimeConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
