package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.StorageCleanupAdminService;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class StorageCleanupAdminControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private StorageCleanupAdminService adminService;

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
        mockMvc.perform(get("/api/v1/admin/storage/cleanup/status"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/storage/cleanup/dead-letters"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/storage/cleanup/dead-letters/" + id + "/retry")
                        .contentType("application/json")
                        .content("{\"reason\":\"Retry after R2 recovery\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesIntegrationStatusViewAndSyncManagePermissionsWithoutExposingPayloads() throws Exception {
        UUID id = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        Instant now = Instant.now();

        when(adminService.getStatus()).thenReturn(
                new StorageCleanupStatusResponse(true, "r2", Map.of("PENDING", 2L, "DEAD_LETTER", 1L), 45L));
        when(adminService.listDeadLetters(any(), any())).thenReturn(
                new PageQuery.PageResult<>(
                        List.of(new StorageCleanupDeadLetterResponse(
                                id, UUID.randomUUID().toString(), "DEAD_LETTER", 5, "R2 error", now, scId)),
                        0, 20, 1L, 1));
        when(adminService.retryDeadLetter(any(), any())).thenReturn(
                new StorageCleanupDeadLetterResponse(
                        id, UUID.randomUUID().toString(), "PENDING", 0, null, now, scId));

        String operatorToken = token("OPERATOR", Set.of("DRAWING_VIEW"));
        String pmToken = token("PM", Set.of("INTEGRATION_STATUS_VIEW"));
        String adminToken = token("ADMIN", Set.of("INTEGRATION_STATUS_VIEW", "INTEGRATION_SYNC_MANAGE"));

        mockMvc.perform(get("/api/v1/admin/storage/cleanup/status")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/storage/cleanup/status")
                        .header("Authorization", "Bearer " + pmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countsByStatus.PENDING").value(2));

        mockMvc.perform(get("/api/v1/admin/storage/cleanup/dead-letters")
                        .header("Authorization", "Bearer " + pmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id.toString()))
                .andExpect(jsonPath("$.items[0].payload").doesNotExist())
                .andExpect(jsonPath("$.items[0].payloadJson").doesNotExist());

        mockMvc.perform(post("/api/v1/admin/storage/cleanup/dead-letters/" + id + "/retry")
                        .header("Authorization", "Bearer " + pmToken)
                        .contentType("application/json")
                        .content("{\"reason\":\"Retry after R2 recovery\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/admin/storage/cleanup/dead-letters/" + id + "/retry")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType("application/json")
                        .content("{\"reason\":\"Retry after R2 recovery\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attempts").value(0));
    }

    private String token(String role, Set<String> rolePerms) {
        UUID userId = UUID.randomUUID();
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(rolePerms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
