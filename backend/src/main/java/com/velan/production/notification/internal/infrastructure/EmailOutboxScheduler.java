package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.internal.application.EmailOutboxDispatcher;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.locks.ReentrantLock;

@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class EmailOutboxScheduler {

    private final EmailOutboxDispatcher dispatcher;
    private final EmailProperties properties;
    private final ReentrantLock localLock = new ReentrantLock();

    public EmailOutboxScheduler(EmailOutboxDispatcher dispatcher, EmailProperties properties) {
        this.dispatcher = dispatcher;
        this.properties = properties != null ? properties : EmailProperties.defaults();
    }

    @Scheduled(fixedDelayString = "${app.notifications.email.poll-interval:PT10S}")
    @SchedulerLock(name = "emailOutboxDispatch", lockAtMostFor = "PT5M", lockAtLeastFor = "PT1S")
    public void dispatchEmailOutbox() {
        if (properties.mode() == EmailMode.DISABLED) {
            return;
        }
        if (!localLock.tryLock()) {
            return;
        }
        try {
            dispatcher.runOnce();
        } finally {
            localLock.unlock();
        }
    }

    @Scheduled(cron = "0 45 2 * * *")
    @SchedulerLock(name = "emailOutboxRetentionCleanup", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public void cleanupExpired() {
        dispatcher.cleanupExpired();
    }
}
