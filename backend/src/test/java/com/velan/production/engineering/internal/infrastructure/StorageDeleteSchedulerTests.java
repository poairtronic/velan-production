package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.application.StorageCleanupProperties;
import com.velan.production.engineering.internal.application.StorageDeleteDispatcher;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StorageDeleteSchedulerTests {

    @Test
    void doesNotScheduleWhenDisabledAndSchedulesWithConfiguredDelayWhenEnabled() {
        StorageDeleteDispatcher dispatcher = mock(StorageDeleteDispatcher.class);
        StorageCleanupProperties disabledProps = new StorageCleanupProperties(
                false, 50, Duration.ofSeconds(5), Duration.ofSeconds(60),
                Duration.ofMinutes(5), Duration.ofMinutes(4), StorageCleanupProperties.DEFAULT_RETRY_DELAYS);

        StorageDeleteScheduler disabledScheduler = new StorageDeleteScheduler(
                dispatcher, disabledProps, lockProvider(), clockProvider(), true);
        disabledScheduler.start();
        assertFalse(disabledScheduler.isScheduled());
        disabledScheduler.stop();

        StorageCleanupProperties enabledProps = new StorageCleanupProperties(
                true, 50, Duration.ofMillis(200), Duration.ofSeconds(60),
                Duration.ofMinutes(5), Duration.ofMinutes(4), StorageCleanupProperties.DEFAULT_RETRY_DELAYS);
        StorageDeleteScheduler enabledScheduler = new StorageDeleteScheduler(
                dispatcher, enabledProps, lockProvider(), clockProvider(), true);
        enabledScheduler.start();
        assertTrue(enabledScheduler.isScheduled());
        enabledScheduler.stop();
        assertFalse(enabledScheduler.isScheduled());
    }

    @Test
    void slowCleanupBatchDoesNotDelayDefaultSchedulerTask() throws Exception {
        CountDownLatch batchEntered = new CountDownLatch(1);
        CountDownLatch releaseBatch = new CountDownLatch(1);
        StorageDeleteDispatcher slowDispatcher = mock(StorageDeleteDispatcher.class);
        when(slowDispatcher.runOnce()).thenAnswer(inv -> {
            batchEntered.countDown();
            releaseBatch.await(5, TimeUnit.SECONDS);
            return 0;
        });

        StorageCleanupProperties fastProps = new StorageCleanupProperties(
                true, 50, Duration.ofMillis(50), Duration.ofSeconds(60),
                Duration.ofMinutes(5), Duration.ofMinutes(4), StorageCleanupProperties.DEFAULT_RETRY_DELAYS);
        StorageDeleteScheduler cleanupScheduler = new StorageDeleteScheduler(
                slowDispatcher, fastProps, lockProvider(), clockProvider(), true);

        ThreadPoolTaskScheduler defaultScheduler = new ThreadPoolTaskScheduler();
        defaultScheduler.setPoolSize(1);
        defaultScheduler.setThreadNamePrefix("default-sched-");
        defaultScheduler.initialize();

        try {
            cleanupScheduler.start();
            assertTrue(batchEntered.await(3, TimeUnit.SECONDS));

            CountDownLatch defaultRan = new CountDownLatch(1);
            AtomicBoolean ranWhileBlocked = new AtomicBoolean(false);
            defaultScheduler.schedule(() -> {
                ranWhileBlocked.set(true);
                defaultRan.countDown();
            }, java.time.Instant.now());

            assertTrue(defaultRan.await(2, TimeUnit.SECONDS));
            assertTrue(ranWhileBlocked.get());
        } finally {
            releaseBatch.countDown();
            cleanupScheduler.stop();
            defaultScheduler.shutdown();
        }
    }

    private static ObjectProvider<LockProvider> lockProvider() {
        LockProvider provider = lockConfig -> Optional.of(() -> { });
        return new ObjectProvider<>() {
            @Override public LockProvider getObject() { return provider; }
            @Override public LockProvider getIfAvailable() { return provider; }
            @Override public LockProvider getIfUnique() { return provider; }
        };
    }

    private static ObjectProvider<Clock> clockProvider() {
        return new ObjectProvider<>() {
            @Override public Clock getObject() { return Clock.systemUTC(); }
            @Override public Clock getIfAvailable() { return Clock.systemUTC(); }
            @Override public Clock getIfUnique() { return Clock.systemUTC(); }
        };
    }
}
