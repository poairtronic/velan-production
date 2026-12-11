package com.velan.production.execution.internal.application;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

import com.velan.production.execution.internal.domain.ProductSetCompletionRepository;
import com.velan.production.shared.audit.AuditService;
import org.junit.jupiter.api.Test;

class ProductSetCompletionServiceTests {

    @Test
    void serviceConstructsWithoutRecalculateForSc() {
        var service = new ProductSetCompletionService(
                mock(ProductSetCompletionRepository.class),
                mock(AuditService.class));
        assertNotNull(service);
    }
}
