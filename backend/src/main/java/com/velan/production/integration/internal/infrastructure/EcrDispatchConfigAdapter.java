package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.internal.application.EcrDispatchConfigPort;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

@Component
class EcrDispatchConfigAdapter implements EcrDispatchConfigPort {

    private final IntegrationProperties properties;

    EcrDispatchConfigAdapter(IntegrationProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Override
    public EcrConnectorMode effectiveMode() {
        return properties.ecr().effectiveMode();
    }

    @Override
    public Duration pollInterval() {
        return properties.ecr().pollInterval();
    }

    @Override
    public Duration staleInFlightAfter() {
        return properties.ecr().staleInFlightAfter();
    }

    @Override
    public int batchSize() {
        return properties.ecr().batchSize();
    }

    @Override
    public List<Duration> retryDelays() {
        return properties.ecr().retryDelays();
    }

    @Override
    public void validatePayload(EcrExceptionPayload payload) {
        EcrRequestMapper.toRmIntakeBody(payload);
    }
}
