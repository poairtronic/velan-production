package com.velan.production.execution.internal.application;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

import com.velan.production.execution.internal.domain.ScCompletionRepository;
import com.velan.production.shared.audit.AuditService;
import org.junit.jupiter.api.Test;

class ScCompletionServiceTests {

    @Test
    void serviceConstructsWithoutRecalculateForSc() {
        var service = new ScCompletionService(
                mock(ScCompletionRepository.class),
                mock(ProductSetCompletionService.class),
                mock(AuditService.class));
        assertNotNull(service);
    }
}
