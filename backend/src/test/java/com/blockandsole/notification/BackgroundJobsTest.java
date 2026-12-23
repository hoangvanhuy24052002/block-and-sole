package com.blockandsole.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.blockandsole.shared.config.SchedulingConfig;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.Scheduled;

/** A slow mail server may hold up email, never the other jobs: refunds, order expiry, releases (review finding I41). */
class BackgroundJobsTest {

    static class OtherJob {
        final AtomicInteger runs = new AtomicInteger();

        @Scheduled(fixedDelay = 50)
        void run() {
            runs.incrementAndGet();
        }
    }

    @Test
    void otherJobsKeepRunningWhileAnEmailHangs() {
        CountDownLatch emailStarted = new CountDownLatch(1);
        CountDownLatch mailServerAnswers = new CountDownLatch(1);
        OutboxSender hanging = mock(OutboxSender.class, call -> {
            if (Set.of("sendDue", "sendEmails").contains(call.getMethod().getName())) {
                emailStarted.countDown();
                mailServerAnswers.await(20, TimeUnit.SECONDS);
            }
            return call.getMethod().getReturnType() == int.class ? 0 : null;
        });
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(SchedulingConfig.class, OutboxPoller.class)
                .withBean(OutboxSender.class, () -> hanging)
                .withBean(OtherJob.class)
                .run(context -> {
                    try {
                        assertThat(emailStarted.await(10, TimeUnit.SECONDS)).isTrue();
                        AtomicInteger runs = context.getBean(OtherJob.class).runs;
                        int before = runs.get();
                        Thread.sleep(1000);
                        assertThat(runs.get()).as("runs of the other job while the email hangs").isGreaterThan(before + 3);
                    } finally {
                        mailServerAnswers.countDown();
                    }
                });
    }
}
