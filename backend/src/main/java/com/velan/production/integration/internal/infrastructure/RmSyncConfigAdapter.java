package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.internal.application.RmSyncConfigPort;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Infrastructure adapter for {@link RmSyncConfigPort}.
 */
@Component
class RmSyncConfigAdapter implements RmSyncConfigPort {

    private final IntegrationProperties properties;
    private final boolean schedulingEnabled;

    RmSyncConfigAdapter(
            IntegrationProperties properties,
            @Value("${app.scheduling.enabled:true}") boolean schedulingEnabled) {
        this.properties = properties;
        this.schedulingEnabled = schedulingEnabled;
    }

    @Override
    public Duration pollInterval() {
        return properties.rm().pollInterval();
    }

    @Override
    public boolean schedulingEnabled() {
        return schedulingEnabled;
    }
}
