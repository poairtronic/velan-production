package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.internal.application.MaterialSyncProperties;
import com.velan.production.order.internal.application.MaterialSyncWorker;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MaterialSyncSchedulerTests {

    @Test
    void scheduledOnlyWhenEnabledAndSlowPollDoesNotDelayDefaultScheduler() throws Exception {
        MaterialSyncWorker worker = mock(MaterialSyncWorker.class);
        MaterialSyncProperties disabledProps = MaterialSyncProperties.defaults();
        MaterialSyncScheduler disabledScheduler = new MaterialSyncScheduler(
                worker, disabledProps, providerOf(cfg -> Optional.of(() -> {})), providerOf(Clock.systemUTC()), true);
        disabledScheduler.start();
        assertFalse(disabledScheduler.isScheduled());
        disabledScheduler.stop();

        CountDownLatch slowStarted = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        when(worker.runOnce()).thenAnswer(inv -> {
            slowStarted.countDown();
            releaseSlow.await(2, TimeUnit.SECONDS);
            return 0;
        });

        MaterialSyncProperties enabledProps = new MaterialSyncProperties(
                true, Duration.ofMillis(20), 20, Duration.ofSeconds(60), 1, Duration.ofMinutes(4));
        MaterialSyncScheduler enabledScheduler = new MaterialSyncScheduler(
                worker, enabledProps, providerOf(cfg -> Optional.of(() -> {})), providerOf(Clock.systemUTC()), true);

        ThreadPoolTaskScheduler defaultScheduler = new ThreadPoolTaskScheduler();
        defaultScheduler.setPoolSize(1);
        defaultScheduler.setThreadNamePrefix("default-sched-");
        defaultScheduler.initialize();

        try {
            enabledScheduler.start();
            assertTrue(enabledScheduler.isScheduled());
            assertTrue(slowStarted.await(2, TimeUnit.SECONDS));

            AtomicLong defaultRanAt = new AtomicLong();
            CountDownLatch defaultDone = new CountDownLatch(1);
            long t0 = System.nanoTime();
            defaultScheduler.execute(() -> {
                defaultRanAt.set((System.nanoTime() - t0) / 1_000_000L);
                defaultDone.countDown();
            });
            assertTrue(defaultDone.await(500, TimeUnit.MILLISECONDS));
            assertTrue(defaultRanAt.get() < 200L, "Default scheduler was delayed by slow material poll");
        } finally {
            releaseSlow.countDown();
            enabledScheduler.stop();
            defaultScheduler.shutdown();
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(instance);
        when(p.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(instance);
        return p;
    }
}
