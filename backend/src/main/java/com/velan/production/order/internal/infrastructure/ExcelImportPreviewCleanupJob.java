package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.internal.application.ImportBatchRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Periodically deletes expired {@code PREVIEWED} rows from {@code import_batches},
 * guarded by ShedLock ({@code excelImportPreviewCleanup}).
 */
@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ExcelImportPreviewCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(ExcelImportPreviewCleanupJob.class);

    private final ImportBatchRepository repository;
    private final AuditService auditService;
    private final Clock utcClock;

    public ExcelImportPreviewCleanupJob(
            ImportBatchRepository repository,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Scheduled(
            cron = "${app.order.excel-import.cleanup-cron:0 */15 * * * *}",
            zone = "${app.scheduling.zone:Asia/Kolkata}")
    @SchedulerLock(name = "excelImportPreviewCleanup", lockAtMostFor = "PT10M", lockAtLeastFor = "PT0S")
    @Transactional
    public void cleanExpiredPreviews() {
        Instant now = Instant.now(utcClock);
        int deletedCount = repository.deleteExpiredPreviewBatches(now);
        if (deletedCount > 0) {
            auditService.record(AuditEvent.of(
                    AuditAction.DELETE,
                    "import_batches",
                    "CLEANUP",
                    null,
                    null,
                    Map.of("deletedPreviewCount", deletedCount, "cutoff", now.toString()),
                    null));
            log.info("Deleted {} expired PREVIEWED import_batches rows", deletedCount);
        } else {
            log.debug("No expired PREVIEWED import_batches rows to delete");
        }
    }
}
