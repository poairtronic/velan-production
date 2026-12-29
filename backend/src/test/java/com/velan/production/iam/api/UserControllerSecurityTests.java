package com.velan.production.iam.api;

import com.velan.production.iam.internal.application.UserManagementService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.PageQuery;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class UserControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private UserManagementService userManagementService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    void unauthenticatedRequestsReturn401AcrossAllNineEndpoints() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/users")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/users").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/users/" + id).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/users/" + id + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/users/" + id + "/reset-password")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/users/" + id + "/unlock")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/users/" + id + "/role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"PM\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/users/" + id + "/sections").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sectionIds\":[]}")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users/stats")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/users/" + id)).andExpect(status().isUnauthorized());
    }

    @Test
    void userWithoutPermissionReceives403ForbiddenAcrossAllNineEndpoints() throws Exception {
        UUID actorId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();
        String token = mockUser(actorId, "PM", Set.of("VIEW_APP_DATA"), false);

        mockMvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(get("/api/v1/users/" + targetId).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(post("/api/v1/users").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"U\",\"employeeId\":\"E1\",\"departmentId\":\"" + deptId
                        + "\",\"login\":\"user.1\",\"role\":\"OPERATOR\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(put("/api/v1/users/" + targetId).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"U\",\"employeeId\":\"E1\",\"departmentId\":\"" + deptId + "\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(patch("/api/v1/users/" + targetId + "/status").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(post("/api/v1/users/" + targetId + "/reset-password")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(post("/api/v1/users/" + targetId + "/unlock")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(put("/api/v1/users/" + targetId + "/role").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"PM\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(put("/api/v1/users/" + targetId + "/sections").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"sectionIds\":[]}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(get("/api/v1/users/stats").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(delete("/api/v1/users/" + targetId).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
    }

    @Test
    void mustChangePasswordUserReceives403PasswordChangeRequired() throws Exception {
        UUID actorId = UUID.randomUUID();
        String token = mockUser(actorId, "ADMIN", Set.of("USER_LIFECYCLE_MANAGE"), true);

        mockMvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    void authorizedAdminReceivesExpected200_400_404_And409Responses() throws Exception {
        UUID actorId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        UUID conflictId = UUID.randomUUID();
        String token = mockUser(actorId, "ADMIN", Set.of("USER_LIFECYCLE_MANAGE"), false);

        when(userManagementService.list(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(userManagementService.getById(missingId))
                .thenThrow(new NotFoundException("User not found"));
        when(userManagementService.updateStatus(conflictId, false, null, actorId))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Cannot deactivate the last active ADMIN"));

        mockMvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/users").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"\",\"employeeId\":\"\",\"login\":\"x\",\"role\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_VALIDATION"));

        mockMvc.perform(get("/api/v1/users/" + missingId).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));

        when(userManagementService.getDirectoryStats())
                .thenReturn(new UserDirectoryStatsResponse(5L, 4L, 1L, 0L));
        mockMvc.perform(get("/api/v1/users/stats").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(5));

        mockMvc.perform(delete("/api/v1/users/" + conflictId + "?reason=cleanup")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        mockMvc.perform(patch("/api/v1/users/" + conflictId + "/status").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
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
