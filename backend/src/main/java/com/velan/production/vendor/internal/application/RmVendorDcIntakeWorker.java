package com.velan.production.vendor.internal.application;

import com.velan.production.integration.api.RmVendorDcInboxPort;
import com.velan.production.integration.api.RmVendorDcPollCompletedEvent;
import com.velan.production.vendor.api.RmVendorDcConsumerPort.ConsumeBatchReport;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Guarded ShedLock + local-lock worker for RM {@code VENDOR_DC} consumption (Phase 35.4).
 * Gated on {@code app.integration.rm.vendor-dc-live}.
 */
@Component
public class RmVendorDcIntakeWorker {

    static final String LOCK_NAME = "rmVendorDcIntake";
    private static final Duration LOCK_AT_MOST_FOR = Duration.ofMinutes(5);
    private static final int DEFAULT_BATCH_SIZE = 50;

    public enum WorkerOutcome {
        COMPLETED,
        SKIPPED_DISABLED,
        SKIPPED_ALREADY_RUNNING
    }

    public record WorkerRunResult(WorkerOutcome outcome, ConsumeBatchReport report) {
    }

    private final RmVendorDcInboxPort inboxPort;
    private final RmVendorDcConsumerService consumerService;
    private final LockProvider lockProvider;
    private final Clock clock;
    private final ReentrantLock localLock = new ReentrantLock();

    @Autowired
    public RmVendorDcIntakeWorker(
            RmVendorDcInboxPort inboxPort,
            RmVendorDcConsumerService consumerService,
            ObjectProvider<LockProvider> lockProvider,
            ObjectProvider<Clock> clockProvider) {
        this.inboxPort = Objects.requireNonNull(inboxPort, "inboxPort must not be null");
        this.consumerService = Objects.requireNonNull(consumerService, "consumerService must not be null");
        this.lockProvider = lockProvider != null
                ? lockProvider.getIfAvailable(() -> cfg -> Optional.of(() -> {}))
                : cfg -> Optional.of(() -> {});
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    @Scheduled(fixedDelayString = "${app.integration.rm.vendor-dc.poll-interval:PT30S}")
    public void scheduledSweep() {
        runOnce();
    }

    @Async("rmIntakeTaskExecutor")
    @EventListener
    public void onPollCompleted(RmVendorDcPollCompletedEvent event) {
        runOnce();
    }

    public WorkerRunResult runOnce() {
        if (!inboxPort.isVendorDcLive()) {
            return new WorkerRunResult(WorkerOutcome.SKIPPED_DISABLED, null);
        }
        if (!localLock.tryLock()) {
            return new WorkerRunResult(WorkerOutcome.SKIPPED_ALREADY_RUNNING, null);
        }

        Optional<SimpleLock> distributedLock = Optional.empty();
        try {
            distributedLock = lockProvider.lock(
                    new LockConfiguration(clock.instant(), LOCK_NAME, LOCK_AT_MOST_FOR, Duration.ZERO));
            if (distributedLock.isEmpty()) {
                return new WorkerRunResult(WorkerOutcome.SKIPPED_ALREADY_RUNNING, null);
            }
            ConsumeBatchReport report = consumerService.consumePendingBatch(DEFAULT_BATCH_SIZE);
            return new WorkerRunResult(WorkerOutcome.COMPLETED, report);
        } finally {
            distributedLock.ifPresent(lock -> lock.unlock());
            localLock.unlock();
        }
    }
}
