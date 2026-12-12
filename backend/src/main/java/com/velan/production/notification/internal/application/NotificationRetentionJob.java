package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.NotificationProperties;
import com.velan.production.notification.api.NotificationRepositoryPort;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

@Component
@ConditionalOnProperty(prefix = "app.notifications", name = "enabled", havingValue = "true")
public class NotificationRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(NotificationRetentionJob.class);

    private final NotificationRepositoryPort repository;
    private final NotificationProperties properties;
    private final Clock clock;

    public NotificationRetentionJob(
            NotificationRepositoryPort repository,
            NotificationProperties properties,
            Clock clock) {
        this.repository = repository;
        this.properties = properties != null ? properties : NotificationProperties.defaults();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Scheduled(cron = "0 30 2 * * *")
    @SchedulerLock(name = "notificationRetentionCleanup", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public int cleanupExpired() {
        Instant now = clock.instant();
        int deleted = repository.deleteExpired(now);
        if (deleted > 0) {
            log.info("Deleted {} expired notification(s) (retentionDays={})", deleted, properties.retentionDays());
        }
        return deleted;
    }
}
