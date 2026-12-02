package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.RmScPollCompletedEvent;
import com.velan.production.order.internal.application.RmScIntakeService.IntakeBatchReport;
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
 * Guarded ShedLock + local-lock worker for RM Size Card intake (Po decision Q2).
 * Invoked immediately after a successful {@code SC} poll and periodically by the fallback sweeper.
 */
@Component
public class RmScIntakeWorker {

    static final String LOCK_NAME = "rmScIntake";
    private static final Duration LOCK_AT_MOST_FOR = Duration.ofMinutes(5);

    public enum WorkerRunOutcome {
        COMPLETED,
        SKIPPED_DISABLED,
        SKIPPED_ALREADY_RUNNING
    }

    public record WorkerRunResult(WorkerRunOutcome outcome, IntakeBatchReport report) {
    }

    private final RmScInboxPort inboxPort;
    private final RmScIntakeService intakeService;
    private final RmScRevisionService revisionService;
    private final LockProvider lockProvider;
    private final Clock clock;
    private final ReentrantLock localLock = new ReentrantLock();

    public RmScIntakeWorker(
            RmScInboxPort inboxPort,
            RmScIntakeService intakeService,
            ObjectProvider<LockProvider> lockProvider,
            ObjectProvider<Clock> clockProvider) {
        this(inboxPort, intakeService, null, lockProvider, clockProvider);
    }

    @Autowired
    public RmScIntakeWorker(
            RmScInboxPort inboxPort,
            RmScIntakeService intakeService,
            ObjectProvider<RmScRevisionService> revisionServiceProvider,
            ObjectProvider<LockProvider> lockProvider,
            ObjectProvider<Clock> clockProvider) {
        this.inboxPort = Objects.requireNonNull(inboxPort, "inboxPort must not be null");
        this.intakeService = Objects.requireNonNull(intakeService, "intakeService must not be null");
        this.revisionService = revisionServiceProvider != null ? revisionServiceProvider.getIfAvailable() : null;
        this.lockProvider = lockProvider != null
                ? lockProvider.getIfAvailable(() -> cfg -> Optional.of(() -> {}))
                : cfg -> Optional.of(() -> {});
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    @Scheduled(fixedDelayString = "${app.integration.rm.intake.poll-interval:PT30S}")
    public void scheduledSweep() {
        runOnce();
    }

    @Async("rmIntakeTaskExecutor")
    @EventListener
    public void onPollCompleted(RmScPollCompletedEvent event) {
        runOnce(event);
    }

    public WorkerRunResult runOnce() {
        return runOnce(null);
    }

    private WorkerRunResult runOnce(RmScPollCompletedEvent pollEvent) {
        if (!inboxPort.getIntakeConfig().enabled()) {
            return new WorkerRunResult(WorkerRunOutcome.SKIPPED_DISABLED, null);
        }
        if (!localLock.tryLock()) {
            return new WorkerRunResult(WorkerRunOutcome.SKIPPED_ALREADY_RUNNING, null);
        }

        Optional<SimpleLock> distributedLock = Optional.empty();
        try {
            distributedLock = lockProvider.lock(
                    new LockConfiguration(clock.instant(), LOCK_NAME, LOCK_AT_MOST_FOR, Duration.ZERO));
            if (distributedLock.isEmpty()) {
                return new WorkerRunResult(WorkerRunOutcome.SKIPPED_ALREADY_RUNNING, null);
            }
            IntakeBatchReport report = intakeService.processOneBatch();
            if (pollEvent != null && revisionService != null) {
                revisionService.handlePollCompletion(pollEvent);
            }
            return new WorkerRunResult(WorkerRunOutcome.COMPLETED, report);
        } finally {
            distributedLock.ifPresent(SimpleLock::unlock);
            localLock.unlock();
        }
    }
}
