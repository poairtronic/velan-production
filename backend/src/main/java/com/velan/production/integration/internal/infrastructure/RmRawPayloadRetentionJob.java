package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.internal.application.RmInboxService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Daily job that nulls {@code rm_inbox_events.raw_payload} older than
 * {@code app.integration.rm.raw-payload-retention-days} (default 90 days),
 * preserving rows and {@code normalized_payload}.
 */
@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RmRawPayloadRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(RmRawPayloadRetentionJob.class);

    private final RmInboxService inboxService;
    private final IntegrationProperties properties;
    private final Clock clock;

    public RmRawPayloadRetentionJob(
            RmInboxService inboxService,
            IntegrationProperties properties,
            ObjectProvider<Clock> clockProvider) {
        this.inboxService = Objects.requireNonNull(inboxService, "inboxService must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Scheduled(
            cron = "${app.integration.rm.raw-payload-cleanup-cron:0 15 3 * * *}",
            zone = "${app.scheduling.zone:Asia/Kolkata}")
    @SchedulerLock(name = "rmRawPayloadCleanup", lockAtMostFor = "PT10M", lockAtLeastFor = "PT0S")
    public int purgeExpiredRawPayloads() {
        Instant cutoff = clock.instant().minus(Duration.ofDays(properties.rm().rawPayloadRetentionDays()));
        int updated = inboxService.purgeExpiredRawPayloads(cutoff);
        if (updated > 0) {
            log.info("RM inbox retention nulled raw_payload on {} rows older than {}", updated, cutoff);
        }
        return updated;
    }
}
