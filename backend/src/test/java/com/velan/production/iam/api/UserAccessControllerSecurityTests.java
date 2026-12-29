package com.velan.production.iam.api;

import com.velan.production.iam.internal.application.RoleCatalogService;
import com.velan.production.iam.internal.application.UserAccessService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class UserAccessControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private RoleCatalogService roleCatalogService;

    @MockitoBean
    private UserAccessService userAccessService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    void unauthenticatedRequestsReturn401AcrossAllEightEndpoints() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/roles")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/roles/OPERATOR")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/permissions/catalog")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users/" + id + "/access")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users/" + id + "/permissions")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/users/" + id + "/access/modules/QUALITY")
                .contentType(MediaType.APPLICATION_JSON).content("{\"state\":\"ALLOW\",\"reason\":\"ok\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/users/" + id + "/access/permissions/QC_FLAG_RAISE")
                .contentType(MediaType.APPLICATION_JSON).content("{\"effect\":\"ALLOW\",\"reason\":\"ok\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/users/" + id + "/access/permissions/QC_FLAG_RAISE?reason=ok"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users/" + id + "/access/pages"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/users/" + id + "/access/pages")
                .contentType(MediaType.APPLICATION_JSON).content("{\"resetToDefaults\":true}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void userWithoutRolePermissionManageGets403Forbidden() throws Exception {
        UUID id = UUID.randomUUID();
        String token = mockUser(UUID.randomUUID(), "PM", Set.of("USER_LIFECYCLE_MANAGE"), false);

        mockMvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(get("/api/v1/permissions/catalog").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(get("/api/v1/users/" + id + "/access").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(put("/api/v1/users/" + id + "/access/modules/QUALITY")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"state\":\"ALLOW\",\"reason\":\"ok\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(delete("/api/v1/users/" + id + "/access/permissions/QC_FLAG_RAISE?reason=ok")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(get("/api/v1/users/" + id + "/access/pages")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
        mockMvc.perform(put("/api/v1/users/" + id + "/access/pages")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"resetToDefaults\":true}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ERR_FORBIDDEN"));
    }

    @Test
    void mustChangePasswordUserGets403PasswordChangeRequired() throws Exception {
        String token = mockUser(UUID.randomUUID(), "ADMIN", Set.of("ROLE_PERMISSION_MANAGE"), true);
        mockMvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ERR_PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    void authorizedAdminReceivesExpected200_400_404_And409Responses() throws Exception {
        UUID id = UUID.randomUUID();
        String token = mockUser(UUID.randomUUID(), "ADMIN", Set.of("ROLE_PERMISSION_MANAGE"), false);

        when(roleCatalogService.listRoles()).thenReturn(List.of());
        when(roleCatalogService.getRole("UNKNOWN")).thenThrow(new NotFoundException("Role not found"));
        when(userAccessService.updateModuleAccess(any(), any(), any(), any(), any()))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Last active ADMIN protected"));

        mockMvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/roles/UNKNOWN").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
        mockMvc.perform(put("/api/v1/users/" + id + "/access/modules/QUALITY")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"state\":\"ALLOW\",\"reason\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ERR_VALIDATION"));
        mockMvc.perform(delete("/api/v1/users/" + id + "/access/permissions/QC_FLAG_RAISE")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ERR_VALIDATION"));
        when(userAccessService.getPageAccess(id))
                .thenReturn(new UserPageAccessResponse(id, "OPERATOR", false, List.of()));
        mockMvc.perform(get("/api/v1/users/" + id + "/access/pages")
                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("OPERATOR"));

        mockMvc.perform(put("/api/v1/users/" + id + "/access/pages")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"resetToDefaults\":true,\"reason\":\"reset\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/users/" + id + "/access/modules/ADMIN_GOVERNANCE")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"state\":\"DENY\",\"reason\":\"test\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ERR_CONFLICT"));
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
