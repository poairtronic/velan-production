package com.velan.production.quality.internal.domain;

import com.velan.production.quality.api.ReleaseReplacementCommand;
import com.velan.production.quality.api.ReleaseReplacementResult;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Repository port for set-based bulk replacement piece release (Phase 32.3).
 */
public interface ReplacementReleasePort {

    List<ReleaseReplacementResult> releaseBulk(
            ReleaseReplacementCommand command,
            UUID actorId,
            Instant now);
}
