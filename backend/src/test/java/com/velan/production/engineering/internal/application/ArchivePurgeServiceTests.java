package com.velan.production.engineering.internal.application;

import com.velan.production.shared.error.ValidationException;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchivePurgeServiceTests {

    @Test
    void validateReasonRejectsShortOrBlankReasons() {
        assertThrows(ValidationException.class, () -> ArchivePurgeService.validateReason(null));
        assertThrows(ValidationException.class, () -> ArchivePurgeService.validateReason("too short"));
    }

    @Test
    void validateReasonAcceptsTenOrMoreCharacters() {
        assertDoesNotThrow(() -> ArchivePurgeService.validateReason("Archive old delivered SCs"));
    }

    @Test
    void cutoffInstantIsInThePast() {
        Instant cutoff = ArchivePurgeService.cutoffInstant(90);
        assertTrue(cutoff.isBefore(Instant.now()));
    }
}
