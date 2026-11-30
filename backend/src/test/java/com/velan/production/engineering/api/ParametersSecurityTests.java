package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ParameterOptionService;
import com.velan.production.engineering.internal.application.ParameterService;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class ParametersSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private ParameterService parameterService;

    @MockitoBean
    private ParameterOptionService optionService;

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
        UUID optId = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/parameters")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/parameters/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/parameters/" + id + "/options")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/parameters/" + id + "/options").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"A\",\"label\":\"A\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/parameters/" + id + "/options/" + optId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"B\"}")).andExpect(status().isUnauthorized());
    }

    @Test
    void viewPermissionAllowsReadsAndDeniesWritesWith403() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        UUID optId = UUID.randomUUID();
        String token = mockUser(userId, "QC", Set.of("MASTER_DATA_VIEW"));

        when(parameterService.list(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(parameterService.getById(paramId)).thenReturn(new ParameterResponse(
                paramId, "P1", "Param 1", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC,
                "mm", null, null, null, true, 0L, Instant.now(), Instant.now()));
        when(optionService.list(paramId)).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/parameters").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/parameters/" + paramId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/parameters/" + paramId + "/options").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/parameters").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"P1\",\"name\":\"Param\",\"kind\":\"DYNAMIC\",\"dataType\":\"NUMERIC\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/parameters/" + paramId + "/options").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"A\",\"label\":\"A\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/parameters/" + paramId + "/options/" + optId + "/status")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void managePermissionAllowsWritesAndDeleteIs405() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        UUID optId = UUID.randomUUID();
        String token = mockUser(adminId, "ADMIN", Set.of("MASTER_DATA_VIEW", "MASTER_DATA_MANAGE"));

        when(parameterService.create(any())).thenReturn(new ParameterResponse(
                paramId, "P1", "Param", ParameterKind.DYNAMIC, ParameterDataType.SINGLE_SELECT,
                null, null, null, null, true, 0L, Instant.now(), Instant.now()));
        when(optionService.create(any(), anyString(), anyString())).thenReturn(
                new ParameterOptionResponse(optId, paramId, "A", "A", 1, true));
        when(optionService.reorder(any(), any())).thenReturn(List.of());

        mockMvc.perform(post("/api/v1/parameters").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"P1\",\"name\":\"Param\",\"kind\":\"DYNAMIC\",\"dataType\":\"SINGLE_SELECT\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/parameters/" + paramId + "/options").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"A\",\"label\":\"A\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/parameters/" + paramId + "/options/reorder").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"optionIds\":[\"" + optId + "\"]}"))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/parameters/" + paramId).header("Authorization", "Bearer " + token))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(delete("/api/v1/parameters/" + paramId + "/options/" + optId).header("Authorization", "Bearer " + token))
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
