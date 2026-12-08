package com.velan.production.order.api;

import java.util.List;
import java.util.UUID;

/**
 * Public module API for reading Phase 21 step tolerances from other modules.
 */
public interface StepTolerancesReadPort {

    List<ToleranceParameterResponse> getStepTolerances(UUID snapshotStepId);
}
