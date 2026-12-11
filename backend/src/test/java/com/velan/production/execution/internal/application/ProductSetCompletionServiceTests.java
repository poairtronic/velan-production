package com.velan.production.execution.internal.application;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;

class ProductSetCompletionServiceTests {

    @Test
    void serviceConstructsWithoutRecalculateForSc() {
        var service = new ProductSetCompletionService(mock(ProductSetCompletionRepository.class));
        assertNotNull(service);
    }
}
