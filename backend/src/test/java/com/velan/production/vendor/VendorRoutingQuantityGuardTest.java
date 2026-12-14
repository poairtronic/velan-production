package com.velan.production.vendor;

import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.vendor.internal.application.VendorRoutingQuantityGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VendorRoutingQuantityGuardTest {

    private NamedParameterJdbcTemplate jdbc;
    private VendorRoutingQuantityGuard guard;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        guard = new VendorRoutingQuantityGuard(jdbc);
    }

    @Test
    void rejectsNonPositiveQuantity() {
        assertThatThrownBy(() -> guard.assertWithinRoutedQuantity(UUID.randomUUID(), UUID.randomUUID(), 0))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void blocksWhenRequestedExceedsRoutedAvailable() {
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(4L);
        assertThatThrownBy(() -> guard.assertWithinRoutedQuantity(UUID.randomUUID(), UUID.randomUUID(), 5))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void allowsWhenRequestedWithinRoutedAvailable() {
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(4L);
        assertThatCode(() -> guard.assertWithinRoutedQuantity(UUID.randomUUID(), UUID.randomUUID(), 4))
                .doesNotThrowAnyException();
    }
}
