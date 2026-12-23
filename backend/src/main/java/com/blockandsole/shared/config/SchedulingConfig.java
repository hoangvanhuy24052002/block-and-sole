package com.blockandsole.shared.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Background jobs. They take turns on Spring Boot's single scheduler thread, except sending email, which has a
 * thread of its own: a slow mail server must not hold up refunds, order expiry or releases (D146).
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {

    /** Only for jobs that name it. Not a default candidate, so Spring Boot still makes the scheduler for all others. */
    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler mailScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("mail-");
        return scheduler;
    }
}
