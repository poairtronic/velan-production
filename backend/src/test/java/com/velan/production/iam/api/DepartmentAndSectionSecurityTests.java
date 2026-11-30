package com.velan.production.iam.api;

import com.velan.production.iam.internal.application.DepartmentService;
import com.velan.production.iam.internal.application.SectionService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class DepartmentAndSectionSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private DepartmentService departmentService;

    @MockitoBean
    private SectionService sectionService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    void unauthenticatedRequestsReturn401AcrossAllTenEndpoints() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/departments")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/departments/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/departments").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"D1\",\"name\":\"Dept\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/departments/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"D1\",\"name\":\"Dept\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/departments/" + id + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}")).andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/sections")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/sections/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/sections").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"S1\",\"name\":\"Sec\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/sections/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"S1\",\"name\":\"Sec\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/sections/" + id + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}")).andExpect(status().isUnauthorized());
    }

    @Test
    void userWithoutPermissionReceives403Forbidden() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = mockUser(userId, "PM", Set.of("VIEW_APP_DATA"), false);
        UUID id = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/departments").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(post("/api/v1/sections").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"S1\",\"name\":\"Sec\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(patch("/api/v1/departments/" + id + "/status").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
    }

    @Test
    void mustChangePasswordUserReceives403PasswordChangeRequired() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = mockUser(userId, "ADMIN", Set.of("USER_LIFECYCLE_MANAGE"), true);

        mockMvc.perform(get("/api/v1/departments").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_PASSWORD_CHANGE_REQUIRED"));
        mockMvc.perform(get("/api/v1/sections").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    void authorizedAdminReceivesExpected200_400_And409Responses() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = mockUser(userId, "ADMIN", Set.of("USER_LIFECYCLE_MANAGE"), false);
        UUID id = UUID.randomUUID();

        when(departmentService.list(any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(sectionService.updateStatus(id, false, null))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Cannot deactivate section"));

        mockMvc.perform(get("/api/v1/departments").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(20));

        mockMvc.perform(post("/api/v1/departments").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"\",\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_VALIDATION"));

        mockMvc.perform(patch("/api/v1/sections/" + id + "/status").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_CONFLICT"));
    }

    private String mockUser(UUID userId, String role, Set<String> rolePerms, boolean mustChangePassword) {
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(mustChangePassword);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(rolePerms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
