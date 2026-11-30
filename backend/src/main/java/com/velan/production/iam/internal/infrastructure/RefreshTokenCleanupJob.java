package com.velan.production.iam.internal.infrastructure;

import com.velan.production.iam.internal.domain.AuthRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.security.SecurityProperties;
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
 * Periodically deletes expired {@code refresh_tokens} rows older than the configured retention window,
 * guarded by ShedLock ({@code refreshTokenCleanup}) and audited when rows are removed.
 */
@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RefreshTokenCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenCleanupJob.class);

    private final AuthRepository authRepository;
    private final SecurityProperties securityProperties;
    private final AuditService auditService;
    private final Clock utcClock;

    public RefreshTokenCleanupJob(
            AuthRepository authRepository,
            SecurityProperties securityProperties,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.authRepository = authRepository;
        this.securityProperties = securityProperties;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Scheduled(
            cron = "${app.security.refresh-cleanup.cron:0 0 3 * * *}",
            zone = "${app.scheduling.zone:Asia/Kolkata}")
    @SchedulerLock(name = "refreshTokenCleanup", lockAtMostFor = "PT10M", lockAtLeastFor = "PT0S")
    @Transactional
    public int cleanExpiredRefreshTokens() {
        Instant cutoff = Instant.now(utcClock).minus(securityProperties.refreshCleanup().retention());
        int deletedCount = authRepository.deleteExpiredRefreshTokens(cutoff);
        if (deletedCount > 0) {
            auditService.record(AuditEvent.of(
                    AuditAction.DELETE,
                    "refresh_tokens",
                    "CLEANUP",
                    null,
                    null,
                    Map.of("deletedCount", deletedCount),
                    "REFRESH_TOKEN_CLEANUP"));
            log.info("Refresh token cleanup deleted {} expired rows", deletedCount);
        }
        return deletedCount;
    }
}
