package com.velan.production.execution;

import com.velan.production.execution.internal.application.PieceOperationRouteService;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PieceOperationRouteServiceTest {

    private NamedParameterJdbcTemplate jdbc;
    private AuditService auditService;
    private PieceOperationRouteService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        auditService = mock(AuditService.class);
        service = new PieceOperationRouteService(jdbc, auditService);
    }

    @Test
    void rejectsInvalidRouteType() {
        assertThatThrownBy(() -> service.setRoute(UUID.randomUUID(), "INVALID", UUID.randomUUID()))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void throwsNotFoundWhenMissing() {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(ResultSetExtractor.class))).thenReturn(null);
        assertThatThrownBy(() -> service.setRoute(UUID.randomUUID(), "VENDOR", UUID.randomUUID()))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsCompletedOperation() {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(ResultSetExtractor.class))).thenReturn("COMPLETED");
        assertThatThrownBy(() -> service.setRoute(UUID.randomUUID(), "VENDOR", UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void updatesRouteAndAuditsForPendingOperation() {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(ResultSetExtractor.class))).thenReturn("PENDING");
        service.setRoute(UUID.randomUUID(), "VENDOR", UUID.randomUUID());
        verify(jdbc).update(anyString(), any(SqlParameterSource.class));
        verify(auditService).record(any());
    }
}
