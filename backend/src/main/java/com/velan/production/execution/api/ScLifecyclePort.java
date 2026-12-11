package com.velan.production.execution.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Public API port for reading and advancing SC completion lifecycle milestones.
 */
public interface ScLifecyclePort {

    Optional<String> findLifecycleStage(UUID scId);

    void advanceToFinalQcPassed(UUID scId, UUID actorId);

    void advanceToPackingConfirmed(UUID scId, UUID actorId);

    void advanceToDispatchPending(UUID scId, UUID actorId);

    void advanceToDispatchConfirmed(UUID scId, UUID actorId);

    void advanceToDelivered(UUID scId, UUID actorId);
}
