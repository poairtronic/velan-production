package com.velan.production.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmScPollCompletedEvent;
import com.velan.production.integration.api.RmScPollCompletedEvent.AutoImportFailure;
import com.velan.production.order.internal.application.RmOnDemandImportService;
import com.velan.production.order.internal.application.RmScSyncReconciliationService;
import com.velan.production.shared.error.NotFoundException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

class RmAutoImportFailureReportingTests {

    @Test
    void failedAutoImportIsRecordedWithScNumberAndReason() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        RmOnDemandImportService importService = mock(RmOnDemandImportService.class);

        when(jdbc.queryForList(contains("FROM sc_headers"), any(MapSqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of());
        when(jdbc.queryForList(contains("FROM rm_inbox_events"), any(MapSqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of("SC-RM-TEST-01"));
        when(importService.importByRmScId("rm-sc-uuid-1", null))
                .thenThrow(new NotFoundException("RM Size Card registry entry not found: rm-sc-uuid-1"));

        RmScSyncReconciliationService service = new RmScSyncReconciliationService(
                jdbc,
                JsonMapper.builder().build(),
                importService,
                "2026-12-01T00:00:00Z");

        List<AutoImportFailure> sink = new ArrayList<>();
        Instant now = Instant.parse("2027-01-02T08:00:00Z");
        service.onRmScPollCompleted(new RmScPollCompletedEvent(
                now, now, true, List.of("rm-sc-uuid-1"), List.of(), sink));

        assertEquals(1, sink.size());
        assertEquals("rm-sc-uuid-1", sink.getFirst().rmScId());
        assertEquals("SC-RM-TEST-01", sink.getFirst().scNumber());
        assertEquals("RM Size Card registry entry not found: rm-sc-uuid-1", sink.getFirst().reason());
    }
}
