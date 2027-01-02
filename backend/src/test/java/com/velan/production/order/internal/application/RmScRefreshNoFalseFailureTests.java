package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmScPollCompletedEvent;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import tools.jackson.databind.ObjectMapper;

class RmScRefreshNoFalseFailureTests {

    @Test
    void concurrentAlreadyImportedConflictIsNotReportedAsRefreshFailure() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        RmOnDemandImportService importService = mock(RmOnDemandImportService.class);

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), org.mockito.ArgumentMatchers.eq(String.class)))
                .thenReturn(List.of());
        when(importService.importByRmScId(org.mockito.ArgumentMatchers.eq("rm-sc-123"), isNull()))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Already imported"));

        RmScSyncReconciliationService service = new RmScSyncReconciliationService(
                jdbc, new ObjectMapper(), importService, "");

        List<RmScPollCompletedEvent.AutoImportFailure> failureSink = new ArrayList<>();
        RmScPollCompletedEvent event = new RmScPollCompletedEvent(
                Instant.now(), Instant.now(), true, List.of("rm-sc-123"), List.of(), failureSink);

        service.onRmScPollCompleted(event);

        assertTrue(failureSink.isEmpty(), "Already-imported ConflictException must not be reported as a failure");
    }

    @Test
    void realImportFailureIsReportedInFailureSink() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        RmOnDemandImportService importService = mock(RmOnDemandImportService.class);

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), org.mockito.ArgumentMatchers.eq(String.class)))
                .thenReturn(List.of());
        when(importService.importByRmScId(org.mockito.ArgumentMatchers.eq("rm-sc-bad"), isNull()))
                .thenThrow(new IllegalStateException("Missing required template mapping"));

        RmScSyncReconciliationService service = new RmScSyncReconciliationService(
                jdbc, new ObjectMapper(), importService, "");

        List<RmScPollCompletedEvent.AutoImportFailure> failureSink = new ArrayList<>();
        RmScPollCompletedEvent event = new RmScPollCompletedEvent(
                Instant.now(), Instant.now(), true, List.of("rm-sc-bad"), List.of(), failureSink);

        service.onRmScPollCompleted(event);

        assertEquals(1, failureSink.size());
        assertEquals("rm-sc-bad", failureSink.getFirst().rmScId());
    }
}
