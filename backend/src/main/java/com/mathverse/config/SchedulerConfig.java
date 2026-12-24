package com.mathverse.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Scheduler configuration for round lifecycle tasks.
 *
 * Scheduling is enabled when {@code app.scheduling.enabled} is true or unset.
 * Isolated-schema integration tests disable background scheduling so dropped
 * throwaway schemas are never queried by lingering scheduler threads.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulerConfig {

    // Scheduled task execution intervals (in milliseconds)
    // Rounds close after their deadline passes; check every 30 seconds
    // fixedDelay prevents overlapping executions - next run starts after previous completes
    private static final long CLOSE_EXPIROUNDS_FIXED_DELAY = 30_000;
}
