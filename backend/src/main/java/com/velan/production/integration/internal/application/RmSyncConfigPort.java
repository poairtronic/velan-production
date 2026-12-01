package com.velan.production.integration.internal.application;

import java.time.Duration;

/**
 * Exposes read-only RM polling schedule configuration to {@code application} services.
 */
public interface RmSyncConfigPort {

    Duration pollInterval();

    boolean schedulingEnabled();
}
