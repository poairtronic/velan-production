package com.velan.production.report;

import com.velan.production.integration.api.StorageDeleteOutboxPort;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Enqueues R2 deletion for daily report files older than 90 days while keeping daily_report_runs metadata.
 */
@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DailyReportRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(DailyReportRetentionJob.class);
    static final int RETENTION_DAYS = 90;

    private final DailyReportRunRepository runRepository;
    private final StorageDeleteOutboxPort storageDeleteOutbox;
    private final Clock clock;

    public DailyReportRetentionJob(
            DailyReportRunRepository runRepository,
            StorageDeleteOutboxPort storageDeleteOutbox,
            Clock clock) {
        this.runRepository = runRepository;
        this.storageDeleteOutbox = storageDeleteOutbox;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Autowired
    public DailyReportRetentionJob(
            DailyReportRunRepository runRepository,
            StorageDeleteOutboxPort storageDeleteOutbox,
            ObjectProvider<Clock> clockProvider) {
        this(
                runRepository,
                storageDeleteOutbox,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Kolkata")
    @SchedulerLock(name = "dailyReportRetention", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void cleanupExpiredReports() {
        int count = cleanupExpiredReports(Instant.now(clock));
        if (count > 0) {
            log.info("Enqueued storage cleanup for {} expired daily report(s)", count);
        }
    }

    public int cleanupExpiredReports(Instant now) {
        Instant cutoff = now.minus(RETENTION_DAYS, ChronoUnit.DAYS);
        List<DailyReportRun> expired = runRepository.findExpiredFiles(cutoff);
        int count = 0;
        for (DailyReportRun run : expired) {
            storageDeleteOutbox.enqueueStorageDeletes(
                    run.id(),
                    List.of(new StorageDeleteOutboxPort.StorageDeleteItem(run.id(), run.storageKey())));
            runRepository.markFileDeleted(run.reportDate(), now);
            count++;
        }
        return count;
    }
}
