package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.UnitService;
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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class UnitsSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private UnitService unitService;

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
        mockMvc.perform(get("/api/v1/units")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/units/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/units").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"mm\",\"name\":\"Millimeter\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/units/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Millimeter\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/units/" + id + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}")).andExpect(status().isUnauthorized());
    }

    @Test
    void viewPermissionAllowsReadsAndDeniesWritesWith403() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID unitId = UUID.randomUUID();
        String token = mockUser(userId, "OPERATOR", Set.of("MASTER_DATA_VIEW"));
        when(unitService.list(any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(unitService.getById(unitId))
                .thenReturn(new UnitResponse(unitId, "mm", "Millimeter", true, 0L, Instant.now(), Instant.now()));

        mockMvc.perform(get("/api/v1/units").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/units/" + unitId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("mm"));

        mockMvc.perform(post("/api/v1/units").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"mm\",\"name\":\"Millimeter\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/units/" + unitId).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Millimeter\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/units/" + unitId + "/status").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void managePermissionAllowsWritesAndNoDeleteEndpointExists() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID unitId = UUID.randomUUID();
        String token = mockUser(adminId, "ADMIN", Set.of("MASTER_DATA_VIEW", "MASTER_DATA_MANAGE"));
        UnitResponse resp = new UnitResponse(unitId, "psi", "PSI", true, 0L, Instant.now(), Instant.now());
        when(unitService.create(anyString(), anyString())).thenReturn(resp);
        when(unitService.updateName(any(), anyString())).thenReturn(resp);
        when(unitService.updateStatus(any(), anyBoolean(), any())).thenReturn(resp);

        mockMvc.perform(post("/api/v1/units").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"psi\",\"name\":\"PSI\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("psi"));

        mockMvc.perform(put("/api/v1/units/" + unitId).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"PSI\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/v1/units/" + unitId + "/status").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false,\"reason\":\"retire\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/units/" + unitId).header("Authorization", "Bearer " + token))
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
