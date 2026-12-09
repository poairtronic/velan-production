package com.velan.production.quality.api;

import com.velan.production.quality.internal.application.ExceptionExecutionDispatcherService;
import com.velan.production.quality.internal.application.ExtraProcessExecutionService;
import com.velan.production.quality.internal.application.ReturnExecutionService;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.PermissionService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AwaitingReplacementReleaseTests {

    @Test
    void rbacAllowsPlanningViewOrPlanningManageAndForbidsOthers() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID replId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T13:00:00Z");

        ExceptionExecutionRepository repo = Mockito.mock(ExceptionExecutionRepository.class);
        AwaitingReplacementReleaseItemResponse item = new AwaitingReplacementReleaseItemResponse(
                UUID.randomUUID(), scId, "SC-1", prodId, "Valve",
                UUID.randomUUID(), "SC-1/Valve/005", replId, "SC-1/Valve/005-R1", 1, now, UUID.randomUUID());
        when(repo.findAwaitingReplacementRelease(scId, prodId, 0, 50))
                .thenReturn(new PageQuery.PageResult<>(List.of(item), 0, 50, 1L, 1));

        // PLANNING_MANAGE allowed (PM)
        PermissionService pmPerm = Mockito.mock(PermissionService.class);
        when(pmPerm.has("PLANNING_VIEW")).thenReturn(false);
        when(pmPerm.has("PLANNING_MANAGE")).thenReturn(true);
        MockMvc pmMvc = buildMvc(repo, pmPerm);
        pmMvc.perform(get("/api/v1/qc/exceptions/awaiting-replacement-release")
                        .param("scId", scId.toString())
                        .param("scProductId", prodId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].replacementSerialNumber").value("SC-1/Valve/005-R1"))
                .andExpect(jsonPath("$.items[0].lineageDepth").value(1));

        // PLANNING_VIEW allowed (OPERATOR/QC/MANAGEMENT)
        PermissionService viewPerm = Mockito.mock(PermissionService.class);
        when(viewPerm.has("PLANNING_VIEW")).thenReturn(true);
        MockMvc viewMvc = buildMvc(repo, viewPerm);
        viewMvc.perform(get("/api/v1/qc/exceptions/awaiting-replacement-release")
                        .param("scId", scId.toString())
                        .param("scProductId", prodId.toString()))
                .andExpect(status().isOk());

        // Size > 200 -> 400
        viewMvc.perform(get("/api/v1/qc/exceptions/awaiting-replacement-release").param("size", "201"))
                .andExpect(status().isBadRequest());

        // Neither -> 403 (ADMIN / DESIGNER)
        PermissionService noPerm = Mockito.mock(PermissionService.class);
        when(noPerm.has("PLANNING_VIEW")).thenReturn(false);
        when(noPerm.has("PLANNING_MANAGE")).thenReturn(false);
        MockMvc forbiddenMvc = buildMvc(repo, noPerm);
        forbiddenMvc.perform(get("/api/v1/qc/exceptions/awaiting-replacement-release"))
                .andExpect(status().isForbidden());
    }

    @Test
    @SuppressWarnings("unchecked")
    void sqlCountIsConstantAtMost2AndFiltersAwaitingReplacementReleaseStatus() throws IOException {
        JdbcTemplate jdbc = Mockito.mock(JdbcTemplate.class);
        AtomicInteger sqlCount = new AtomicInteger();

        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenAnswer(inv -> {
            sqlCount.incrementAndGet();
            return 1L;
        });
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(inv -> {
            sqlCount.incrementAndGet();
            return List.of();
        });

        ObjectProvider<JdbcTemplate> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);
        JdbcExceptionExecutionRepository repo = new JdbcExceptionExecutionRepository(provider);

        repo.findAwaitingReplacementRelease(UUID.randomUUID(), UUID.randomUUID(), 0, 50);
        assertEquals(2, sqlCount.get());
        assertTrue(sqlCount.get() <= 2);

        String src = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcExceptionExecutionRepository.java"));
        int idx = src.indexOf("findAwaitingReplacementRelease");
        String body = src.substring(idx);
        assertTrue(body.contains("rep.status = 'AWAITING_REPLACEMENT_RELEASE'"));
        assertTrue(body.contains("qe.status = 'EXECUTED'"));
        assertTrue(body.contains("piece_replacement_lineage"));
    }

    private static MockMvc buildMvc(ExceptionExecutionRepository repo, PermissionService perm) {
        ExceptionExecutionDispatcherService dispatcher = new ExceptionExecutionDispatcherService(
                Mockito.mock(ExtraProcessExecutionService.class),
                Mockito.mock(ReturnExecutionService.class),
                repo,
                perm);
        return MockMvcBuilders.standaloneSetup(new ExceptionExecutionController(dispatcher))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }
}
