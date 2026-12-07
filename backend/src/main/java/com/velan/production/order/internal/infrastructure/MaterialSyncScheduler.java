package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.internal.application.MaterialSyncProperties;
import com.velan.production.order.internal.application.MaterialSyncWorker;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.locks.ReentrantLock;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Dedicated single-thread scheduler for {@link MaterialSyncWorker} (Q22-13, Q20-27 precedent).
 * Does not share Spring's default {@code @Scheduled} thread pool.
 */
@Component
public class MaterialSyncScheduler implements SmartLifecycle {

    static final String LOCK_NAME = "materialSyncPoller";
    private static final Duration LOCK_AT_LEAST_FOR = Duration.ofSeconds(1);

    private final MaterialSyncWorker worker;
    private final MaterialSyncProperties properties;
    private final LockProvider lockProvider;
    private final Clock clock;
    private final boolean schedulingEnabled;
    private final ReentrantLock localLock = new ReentrantLock();

    private volatile boolean running;
    private ThreadPoolTaskScheduler taskScheduler;
    private ScheduledFuture<?> scheduledFuture;

    public MaterialSyncScheduler(
            MaterialSyncWorker worker,
            MaterialSyncProperties properties,
            ObjectProvider<LockProvider> lockProvider,
            ObjectProvider<Clock> clockProvider,
            @Value("${app.scheduling.enabled:true}") boolean schedulingEnabled) {
        this.worker = Objects.requireNonNull(worker, "worker must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        LockProvider resolved = lockProvider != null ? lockProvider.getIfAvailable() : null;
        this.lockProvider = resolved != null ? resolved : cfg -> Optional.empty();
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
        this.schedulingEnabled = schedulingEnabled;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        if (!schedulingEnabled || !properties.enabled()) {
            running = true;
            return;
        }
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(properties.schedulerPoolSize());
        scheduler.setThreadNamePrefix("material-sync-");
        scheduler.setDaemon(true);
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(10);
        scheduler.initialize();

        this.taskScheduler = scheduler;
        this.scheduledFuture = scheduler.scheduleWithFixedDelay(this::runGuarded, properties.pollInterval());
        this.running = true;
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        if (scheduledFuture != null) {
            scheduledFuture.cancel(false);
            scheduledFuture = null;
        }
        if (taskScheduler != null) {
            taskScheduler.shutdown();
            taskScheduler = null;
        }
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public boolean isScheduled() {
        return scheduledFuture != null && !scheduledFuture.isCancelled();
    }

    void runGuarded() {
        if (!properties.enabled()) {
            return;
        }
        if (!localLock.tryLock()) {
            return;
        }
        try {
            DefaultLockingTaskExecutor executor = new DefaultLockingTaskExecutor(lockProvider);
            executor.executeWithLock(
                    (Runnable) worker::runOnce,
                    new LockConfiguration(
                            Instant.now(clock),
                            LOCK_NAME,
                            properties.lockAtMostFor(),
                            LOCK_AT_LEAST_FOR));
        } finally {
            localLock.unlock();
        }
    }
}
