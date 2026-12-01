package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import java.time.Duration;
import java.util.List;

/**
 * Application-layer port exposing ECR dispatcher configuration and payload validation
 * without coupling application services to infrastructure classes.
 */
public interface EcrDispatchConfigPort {

    EcrConnectorMode effectiveMode();

    Duration pollInterval();

    Duration staleInFlightAfter();

    int batchSize();

    List<Duration> retryDelays();

    void validatePayload(EcrExceptionPayload payload);
}
