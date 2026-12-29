package com.velan.production.shared.audit;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Optional scheduled retention cleanup for audit logs older than 30 days.
 * Disabled by default; enable via app.audit.retention-enabled=true.
 */
@Component
@ConditionalOnProperty(prefix = "app.audit", name = "retention-enabled", havingValue = "true")
public class AuditRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(AuditRetentionJob.class);

    private final AuditQueryService auditQueryService;
    private final int retentionDays;

    public AuditRetentionJob(
            AuditQueryService auditQueryService,
            @Value("${app.audit.retention-days:30}") int retentionDays) {
        this.auditQueryService = auditQueryService;
        this.retentionDays = Math.max(AuditQueryService.MIN_RETENTION_DAYS, retentionDays);
    }

    @Scheduled(cron = "0 15 3 * * *")
    @SchedulerLock(name = "auditLogRetentionCleanup", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void cleanupExpired() {
        AuditQueryService.PurgeResult result = auditQueryService.purgeOlderThan(
                retentionDays,
                AuditService.SYSTEM_ACTOR_ID,
                "SYSTEM",
                "Scheduled " + retentionDays + "-day audit log retention cleanup");
        if (result.deletedCount() > 0) {
            log.info("Deleted {} expired audit log(s) older than {} days (cutoff={})",
                    result.deletedCount(), retentionDays, result.cutoff());
        }
    }
}
