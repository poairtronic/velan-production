package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.shared.error.CorrelationIdFilter;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class RmSyncAdminSecurityTests {

    private static final String BASE = "/api/v1/admin/integrations/rm";

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private CorrelationIdFilter correlationIdFilter;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private RmSyncAdminFacade queryService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(correlationIdFilter, springSecurityFilterChain)
                .build();
    }

    private String tokenFor(UUID userId, String role, Set<String> perms) {
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(perms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(get(BASE + "/status")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/runs")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/inbox/summary")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/inbox")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/inbox/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(BASE + "/refresh")).andExpect(status().isUnauthorized());
    }

    @Test
    void nonIntegrationRolesReceive403OnAllEndpoints() throws Exception {
        UUID id = UUID.randomUUID();
        for (String role : List.of("OPERATOR", "QC", "DESIGNER", "MANAGEMENT")) {
            String jwt = tokenFor(UUID.randomUUID(), role, Set.of("VIEW_APP_DATA"));
            mockMvc.perform(get(BASE + "/status").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(BASE + "/runs").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(BASE + "/inbox/summary").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(BASE + "/inbox").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(BASE + "/inbox/" + id).header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(BASE + "/refresh").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void pmCanViewStatusRunsAndSummaryButGets403OnInboxAndRefresh() throws Exception {
        UUID id = UUID.randomUUID();
        String pmJwt = tokenFor(UUID.randomUUID(), "PM", Set.of("INTEGRATION_STATUS_VIEW"));

        when(queryService.getStatus()).thenReturn(new RmStatusResponse(
                RmConnectorMode.DISABLED, false, "PT5M", null, Map.of(), Map.of(), null, null, null, null));
        when(queryService.listRuns(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0, 0));
        when(queryService.getInboxSummary())
                .thenReturn(new RmInboxSummaryResponse(Map.of(), null, null));

        mockMvc.perform(get(BASE + "/status").header("Authorization", "Bearer " + pmJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("DISABLED"));
        mockMvc.perform(get(BASE + "/runs").header("Authorization", "Bearer " + pmJwt))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE + "/inbox/summary").header("Authorization", "Bearer " + pmJwt))
                .andExpect(status().isOk());

        mockMvc.perform(get(BASE + "/inbox").header("Authorization", "Bearer " + pmJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(BASE + "/inbox/" + id).header("Authorization", "Bearer " + pmJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/refresh").header("Authorization", "Bearer " + pmJwt))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanAccessAllEndpointsAndRefreshMapsOutcomesCleanly() throws Exception {
        UUID id = UUID.randomUUID();
        String adminJwt = tokenFor(
                UUID.randomUUID(),
                "ADMIN",
                Set.of("INTEGRATION_STATUS_VIEW", "INTEGRATION_SYNC_MANAGE"));

        when(queryService.listInbox(any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0, 0));
        when(queryService.getInboxDetail(id))
                .thenReturn(new RmInboxDetailResponse(
                        id, "SC", "ext-1", "SC-1", "a".repeat(64), "{}", null, "PENDING",
                        Instant.now(), Instant.now(), null, null));

        String corrId = UUID.randomUUID().toString();
        mockMvc.perform(get(BASE + "/inbox")
                        .header("Authorization", "Bearer " + adminJwt)
                        .header("X-Correlation-Id", corrId))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Correlation-Id", corrId));

        mockMvc.perform(get(BASE + "/inbox/" + id).header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()));

        when(queryService.triggerManualRefresh(any(), any())).thenReturn(
                new RmSyncAdminFacade.RmRefreshResult(
                        true,
                        new RmRefreshResponse("COMPLETED", Map.of("SC", "SUCCESS"), "RM sync completed")));
        mockMvc.perform(post(BASE + "/refresh")
                        .header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entityTypes\":[\"SC\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("COMPLETED"));

        when(queryService.triggerManualRefresh(any(), any())).thenReturn(
                new RmSyncAdminFacade.RmRefreshResult(
                        false,
                        new RmRefreshResponse("ALREADY_RUNNING", Map.of(), "RM sync is already running")));
        mockMvc.perform(post(BASE + "/refresh").header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.outcome").value("ALREADY_RUNNING"));
    }
}
