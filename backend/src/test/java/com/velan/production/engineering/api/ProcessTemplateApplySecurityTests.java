package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.TemplateApplyService;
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
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class ProcessTemplateApplySecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private TemplateApplyService applyService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        UUID id = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/process-templates/" + id + "/apply-preview")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"operationIds\":[]}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/process-templates/" + id + "/apply")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"name\":\"T\",\"operationIds\":[],\"applyToExisting\":false}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/process-templates/" + id + "/apply-reports"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/process-templates/" + id + "/apply-reports/" + reportId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void onlyAdminAndPmCanPreviewApplyAndReadApplyReports() throws Exception {
        UUID id = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        when(applyService.preview(any(), any())).thenReturn(
                new TemplateApplyPreviewResponse(id, 0L, "tok", 0, 0, 0, List.of()));
        when(applyService.saveWithApply(any(), any())).thenReturn(
                new TemplateApplyReportResponse(reportId, id, 1L, true, "tok", UUID.randomUUID(),
                        Instant.now(), 0, 0, 0, 0, List.of()));
        when(applyService.listReports(any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(applyService.getReport(id, reportId)).thenReturn(
                new TemplateApplyReportResponse(reportId, id, 1L, true, "tok", UUID.randomUUID(),
                        Instant.now(), 0, 0, 0, 0, List.of()));

        for (String role : List.of("ADMIN", "PM")) {
            String token = mockUser(UUID.randomUUID(), role, Set.of("TEMPLATE_VIEW", "TEMPLATE_MANAGE"));
            mockMvc.perform(post("/api/v1/process-templates/" + id + "/apply-preview")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"version\":0,\"operationIds\":[]}"))
                    .andExpect(status().isOk());
            mockMvc.perform(post("/api/v1/process-templates/" + id + "/apply")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"version\":0,\"name\":\"T\",\"operationIds\":[],\"applyToExisting\":false}"))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/v1/process-templates/" + id + "/apply-reports")
                    .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/v1/process-templates/" + id + "/apply-reports/" + reportId)
                    .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
        }

        for (String role : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            String token = mockUser(UUID.randomUUID(), role, Set.of("TEMPLATE_VIEW"));
            mockMvc.perform(post("/api/v1/process-templates/" + id + "/apply-preview")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"version\":0,\"operationIds\":[]}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/process-templates/" + id + "/apply")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"version\":0,\"name\":\"T\",\"operationIds\":[],\"applyToExisting\":false}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/process-templates/" + id + "/apply-reports")
                    .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/process-templates/" + id + "/apply-reports/" + reportId)
                    .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    private String mockUser(UUID userId, String role, Set<String> permissions) {
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(permissions);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
