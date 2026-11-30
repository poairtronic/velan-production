package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.OperationLinkService;
import com.velan.production.engineering.internal.application.OperationService;
import com.velan.production.engineering.internal.domain.OperationKind;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class OperationsSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private OperationService operationService;

    @MockitoBean
    private OperationLinkService linkService;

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
        mockMvc.perform(get("/api/v1/operations")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/operations/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/operations/" + id + "/checklists")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/operations/" + id + "/parameters")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/operations/" + id + "/machines")).andExpect(status().isUnauthorized());
    }

    @Test
    void viewPermissionAllowsReadsAndDeniesWritesWith403() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        String token = mockUser(userId, "OPERATOR", Set.of("MASTER_DATA_VIEW"));

        when(operationService.list(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(operationService.getById(opId)).thenReturn(new OperationDetailResponse(
                opId, "OP10", "Turn", secId, "Turning", OperationKind.IN_HOUSE, true,
                0L, 0L, 0L, 0L, 0L, List.of(), List.of(), List.of(), List.of(), List.of(),
                Instant.now(), Instant.now()));

        mockMvc.perform(get("/api/v1/operations").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/operations/" + opId).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/operations/" + opId + "/checklists").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/operations/" + opId + "/parameters").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/operations/" + opId + "/machines").header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/operations").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"OP10\",\"name\":\"Turn\",\"sectionId\":\"" + secId + "\",\"kind\":\"IN_HOUSE\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/operations/" + opId + "/machines").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"machineId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void managePermissionAllowsWritesAndOperationDeleteIs405() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID clId = UUID.randomUUID();
        String token = mockUser(adminId, "ADMIN", Set.of("MASTER_DATA_VIEW", "MASTER_DATA_MANAGE"));

        when(operationService.create(any())).thenReturn(new OperationResponse(
                opId, "OP10", "Turn", secId, "Turning", OperationKind.IN_HOUSE, true,
                0L, 0L, 0L, 0L, 0L, Instant.now(), Instant.now()));
        when(linkService.reorderChecklists(any(), any())).thenReturn(List.of());

        mockMvc.perform(post("/api/v1/operations").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"OP10\",\"name\":\"Turn\",\"sectionId\":\"" + secId + "\",\"kind\":\"IN_HOUSE\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/operations/" + opId + "/checklists/reorder")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"checklistIds\":[\"" + clId + "\"]}"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/operations/" + opId + "/checklists/" + clId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        mockMvc.perform(delete("/api/v1/operations/" + opId).header("Authorization", "Bearer " + token))
                .andExpect(status().isMethodNotAllowed());
    }

    private String mockUser(UUID userId, String role, Set<String> perms) {
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(perms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
