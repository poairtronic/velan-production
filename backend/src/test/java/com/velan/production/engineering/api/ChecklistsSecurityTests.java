package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ChecklistParameterService;
import com.velan.production.engineering.internal.application.ChecklistService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class ChecklistsSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private ChecklistService checklistService;

    @MockitoBean
    private ChecklistParameterService linkService;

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
        mockMvc.perform(get("/api/v1/checklists")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/checklists/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/checklists/" + id + "/parameters")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/checklists").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"CL1\",\"name\":\"CL\"}")).andExpect(status().isUnauthorized());
    }

    @Test
    void viewPermissionAllowsReadsAndDeniesWritesWith403() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID clId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        String token = mockUser(userId, "DESIGNER", Set.of("MASTER_DATA_VIEW"));

        when(checklistService.list(any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(checklistService.getById(clId)).thenReturn(new ChecklistDetailResponse(
                clId, "CL1", "CL 1", null, true, 0L, 0L, List.of(), Instant.now(), Instant.now()));
        when(linkService.list(clId)).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/checklists").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/checklists/" + clId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/checklists/" + clId + "/parameters").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/checklists").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CL1\",\"name\":\"CL 1\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/checklists/" + clId + "/parameters").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameterId\":\"" + paramId + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/checklists/" + clId + "/parameters/" + paramId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void managePermissionAllowsWritesAndChecklistDeleteIs405() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID clId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        String token = mockUser(adminId, "ADMIN", Set.of("MASTER_DATA_VIEW", "MASTER_DATA_MANAGE"));

        when(checklistService.create(any())).thenReturn(new ChecklistResponse(
                clId, "CL1", "CL 1", null, true, 0L, 0L, Instant.now(), Instant.now()));
        when(linkService.reorder(any(), any())).thenReturn(List.of());

        mockMvc.perform(post("/api/v1/checklists").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CL1\",\"name\":\"CL 1\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(patch("/api/v1/checklists/" + clId + "/status").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/checklists/" + clId + "/parameters/reorder")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameterIds\":[\"" + paramId + "\"]}"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/checklists/" + clId + "/parameters/" + paramId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        // No hard delete on checklist itself
        mockMvc.perform(delete("/api/v1/checklists/" + clId).header("Authorization", "Bearer " + token))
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
