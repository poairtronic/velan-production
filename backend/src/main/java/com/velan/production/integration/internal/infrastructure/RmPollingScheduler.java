package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.internal.application.RmSyncService;
import com.velan.production.integration.internal.domain.RmSyncTriggerType;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled RM polling trigger. Delegates to {@link RmSyncService} which holds the ShedLock
 * ({@code rmSyncPoll}) and no-ops when mode is not {@code LIVE}.
 */
@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RmPollingScheduler {

    private final RmSyncService rmSyncService;

    public RmPollingScheduler(RmSyncService rmSyncService) {
        this.rmSyncService = Objects.requireNonNull(rmSyncService, "rmSyncService must not be null");
    }

    @Scheduled(fixedDelayString = "${app.integration.rm.poll-interval:PT5M}")
    public void pollRm() {
        rmSyncService.runSync(RmSyncTriggerType.SCHEDULED, null);
    }
}
