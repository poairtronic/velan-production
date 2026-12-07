package com.velan.production.order.api;

import com.velan.production.order.internal.application.MaterialStatusService;
import com.velan.production.shared.security.JwtService;
import com.velan.production.shared.security.PermissionRepository;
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
class MaterialGateControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;
    @Autowired
    private FilterChainProxy springSecurityFilterChain;
    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;
    @MockitoBean
    private MaterialStatusService materialStatusService;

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
        mockMvc.perform(get("/api/v1/size-cards/" + id + "/material-status"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/size-cards/" + id + "/material-status/refresh"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/size-cards/" + id + "/products/" + id + "/material-issued")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Confirmed by stores\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/size-cards/" + id + "/products/" + id + "/material-issued/revoke")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Wrong item overridden\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesMaterialPermissionsAcrossAllSixRoles() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID spId = UUID.randomUUID();

        when(materialStatusService.getMaterialStatus(scId))
                .thenReturn(new MaterialStatusResponse(scId, "SC-1", "ACTIVE", List.of()));
        when(materialStatusService.refreshFromRm(scId))
                .thenReturn(new MaterialRefreshResponse(scId, "SC-1", 0, 0, 0));
        when(materialStatusService.manualOverride(any(), any(), any(), any()))
                .thenReturn(new MaterialOverrideResponse(scId, "RM-1", "ISSUED", "MANUAL", 0, 0, List.of()));
        when(materialStatusService.revokeManualOverride(any(), any(), any(), any()))
                .thenReturn(new MaterialOverrideResponse(scId, "RM-1", "NOT_ISSUED", "MANUAL", 0, 0, List.of()));

        for (String role : List.of("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            String readToken = token(role, Set.of("RM_MATERIAL_STATUS_VIEW"));
            mockMvc.perform(get("/api/v1/size-cards/" + scId + "/material-status")
                            .header("Authorization", "Bearer " + readToken))
                    .andExpect(status().isOk());
        }

        for (String role : List.of("ADMIN", "PM")) {
            String writeToken = token(role, Set.of("MATERIAL_ISSUED_SET_MANUAL"));
            mockMvc.perform(post("/api/v1/size-cards/" + scId + "/material-status/refresh")
                            .header("Authorization", "Bearer " + writeToken))
                    .andExpect(status().isOk());
            mockMvc.perform(post("/api/v1/size-cards/" + scId + "/products/" + spId + "/material-issued")
                            .header("Authorization", "Bearer " + writeToken)
                            .header("Idempotency-Key", "k1")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"Confirmed by stores\"}"))
                    .andExpect(status().isOk());
            mockMvc.perform(post("/api/v1/size-cards/" + scId + "/products/" + spId + "/material-issued/revoke")
                            .header("Authorization", "Bearer " + writeToken)
                            .header("Idempotency-Key", "k2")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"Wrong item overridden\"}"))
                    .andExpect(status().isOk());
        }

        for (String deniedRole : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            String deniedToken = token(deniedRole, Set.of("RM_MATERIAL_STATUS_VIEW"));
            mockMvc.perform(post("/api/v1/size-cards/" + scId + "/material-status/refresh")
                            .header("Authorization", "Bearer " + deniedToken))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/size-cards/" + scId + "/products/" + spId + "/material-issued")
                            .header("Authorization", "Bearer " + deniedToken)
                            .header("Idempotency-Key", "k3")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"Confirmed by stores\"}"))
                    .andExpect(status().isForbidden());
        }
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
