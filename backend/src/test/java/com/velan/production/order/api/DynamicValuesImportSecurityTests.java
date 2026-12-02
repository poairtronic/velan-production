package com.velan.production.order.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.application.DynamicValuesImportCommitService;
import com.velan.production.order.internal.application.DynamicValuesImportHistoryService;
import com.velan.production.order.internal.application.DynamicValuesImportPreviewService;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.JwtService;
import com.velan.production.shared.security.PermissionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
class DynamicValuesImportSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private DynamicValuesImportPreviewService previewService;

    @MockitoBean
    private DynamicValuesImportCommitService commitService;

    @MockitoBean
    private DynamicValuesImportHistoryService historyService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        mockMvc.perform(get("/api/v1/dynamic-values/import/template"))
                .andExpect(status().isUnauthorized());

        MockMultipartFile file = new MockMultipartFile("file", "dyn.xlsx", "application/octet-stream", new byte[]{1});
        mockMvc.perform(multipart("/api/v1/dynamic-values/import/preview")
                        .file(file)
                        .param("scopeType", "SC")
                        .param("scopeId", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/dynamic-values/import/commit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"importBatchId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isUnauthorized());

        UUID batchId = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/dynamic-values/imports"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/dynamic-values/imports/" + batchId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/dynamic-values/imports/" + batchId + "/errors.csv"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void templatePreviewAndCommitEnforceDrawingUploadPermissionAcrossAllSixRoles() throws Exception {
        when(previewService.generateTemplate()).thenReturn(new byte[]{1, 2, 3});
        UUID scopeId = UUID.randomUUID();
        UUID batchId = UUID.randomUUID();
        when(previewService.preview(any(), any(), any())).thenReturn(new DynamicValuesPreviewResponse(
                batchId, DynamicValuesScopeType.SC, scopeId, "dyn.xlsx",
                Instant.now(), new DynamicValuesPreviewResponse.Summary(1, 1, 1, 0, 1),
                List.of(), List.of()));
        when(commitService.commit(any(), any())).thenReturn(new DynamicValuesCommitResponse(
                batchId, DynamicValuesScopeType.SC, scopeId, "COMMITTED",
                new DynamicValuesCommitResponse.Summary(1, 1, 1, 0, 1, 1),
                List.of(), Instant.now()));

        String designerToken = tokenWith("DESIGNER", Set.of("DRAWING_UPLOAD"));
        mockMvc.perform(get("/api/v1/dynamic-values/import/template")
                        .header("Authorization", "Bearer " + designerToken))
                .andExpect(status().isOk());

        MockMultipartFile file = new MockMultipartFile("file", "dyn.xlsx", "application/octet-stream", new byte[]{1});
        mockMvc.perform(multipart("/api/v1/dynamic-values/import/preview")
                        .file(file)
                        .param("scopeType", "SC")
                        .param("scopeId", scopeId.toString())
                        .header("Authorization", "Bearer " + designerToken))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/dynamic-values/import/commit")
                        .header("Authorization", "Bearer " + designerToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"importBatchId\":\"" + batchId + "\"}"))
                .andExpect(status().isOk());

        for (String role : List.of("ADMIN", "PM", "OPERATOR", "QC", "MANAGEMENT")) {
            String deniedToken = tokenWith(role, Set.of("SC_STATUS_VIEW", "SC_MANUAL_EXCEL_INTAKE"));
            mockMvc.perform(get("/api/v1/dynamic-values/import/template")
                            .header("Authorization", "Bearer " + deniedToken))
                    .andExpect(status().isForbidden());

            mockMvc.perform(multipart("/api/v1/dynamic-values/import/preview")
                            .file(file)
                            .param("scopeType", "SC")
                            .param("scopeId", scopeId.toString())
                            .header("Authorization", "Bearer " + deniedToken))
                    .andExpect(status().isForbidden());

            mockMvc.perform(post("/api/v1/dynamic-values/import/commit")
                            .header("Authorization", "Bearer " + deniedToken)
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"importBatchId\":\"" + batchId + "\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void historyAndErrorReportEnforcePermissionsAcrossAllSixRoles() throws Exception {
        UUID batchId = UUID.randomUUID();
        UUID scopeId = UUID.randomUUID();
        when(historyService.list(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(historyService.getDetail(batchId)).thenReturn(new DynamicValuesImportDetailResponse(
                batchId, "EXCEL", DynamicValuesScopeType.SC, scopeId, "SC-1", "dyn.xlsx",
                "a".repeat(64), 120, false, "COMMITTED", false, Instant.now(),
                new DynamicValuesImportSummaryResponse.ActorSummary(UUID.randomUUID(), "EMP-D", "Designer"),
                Instant.now(),
                new DynamicValuesImportSummaryResponse.ActorSummary(UUID.randomUUID(), "EMP-D", "Designer"),
                Instant.now(),
                new DynamicValuesImportDetailResponse.Summary(1, 1, 1, 0, 1, 1),
                List.of(), List.of(), List.of()));
        when(historyService.exportErrorsCsv(batchId))
                .thenReturn("Row Number,Product Code,Column,Error Code,Message\r\n".getBytes());

        Map<String, Set<String>> allowedRoles = Map.of(
                "ADMIN", Set.of("AUDIT_LOGS_VIEW"),
                "PM", Set.of("TOLERANCE_REVIEW"),
                "DESIGNER", Set.of("DRAWING_UPLOAD"));
        for (Map.Entry<String, Set<String>> entry : allowedRoles.entrySet()) {
            String token = tokenWith(entry.getKey(), entry.getValue());
            mockMvc.perform(get("/api/v1/dynamic-values/imports")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/v1/dynamic-values/imports/" + batchId)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/v1/dynamic-values/imports/" + batchId + "/errors.csv")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
        }

        for (String deniedRole : List.of("OPERATOR", "QC", "MANAGEMENT")) {
            String deniedToken = tokenWith(deniedRole, Set.of("DRAWING_VIEW", "SC_STATUS_VIEW", "REPORTS_VIEW"));
            mockMvc.perform(get("/api/v1/dynamic-values/imports")
                            .header("Authorization", "Bearer " + deniedToken))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/dynamic-values/imports/" + batchId)
                            .header("Authorization", "Bearer " + deniedToken))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/dynamic-values/imports/" + batchId + "/errors.csv")
                            .header("Authorization", "Bearer " + deniedToken))
                    .andExpect(status().isForbidden());
        }
    }

    private String tokenWith(String role, Set<String> perms) {
        UUID userId = UUID.randomUUID();
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(perms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
