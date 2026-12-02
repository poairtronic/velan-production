package com.velan.production.order.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.order.internal.application.RmOnDemandImportService;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.ScStatus;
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
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 6-role security matrix tests for Phase 18.6 RM intake status, available catalog, and on-demand import.
 * Written for Neon DB / full security verification; not executed in no-DB build checks.
 */
@SpringBootTest
@ActiveProfiles("test")
class RmOnDemandImportSecurityTests {

    private static final String BASE = "/api/v1/rm-intake";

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
    private RmOnDemandImportService onDemandImportService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(correlationIdFilter, springSecurityFilterChain)
                .build();
    }

    private String tokenFor(String role, Set<String> permissions) {
        UUID userId = UUID.randomUUID();
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(permissions);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        mockMvc.perform(get(BASE + "/status")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/available")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(BASE + "/available/rm-1/import")).andExpect(status().isUnauthorized());
    }

    @Test
    void designerOperatorQcAndManagementAreDenied() throws Exception {
        for (String role : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            String jwt = tokenFor(role, Set.of("VIEW_APP_DATA"));
            mockMvc.perform(get(BASE + "/status").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(BASE + "/available").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(BASE + "/available/rm-1/import").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void pmAndAdminPermissionsEnforcedAcrossStatusAvailableAndImport() throws Exception {
        when(onDemandImportService.getIntakeStatus()).thenReturn(new RmIntakeStatusResponse(
                true, RmContractVersion.V1, 20, 3, Instant.now(), Instant.now(), Instant.now(), true,
                5L, 2L, 10L, 1L));
        when(onDemandImportService.listAvailable(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0, 0));
        when(onDemandImportService.importByRmScId(eq("rm-1"), any())).thenReturn(new SizeCardDetailResponse(
                UUID.randomUUID(), "SC-RM-1", UUID.randomUUID(), "PO-RM-1", IntakeSource.RM,
                ScStatus.DRAFT_INTAKE, "rm-1", null, null, null, 0L, UUID.randomUUID(),
                Instant.now(), Instant.now(), List.of()));

        String viewOnlyJwt = tokenFor("PM", Set.of("INTEGRATION_STATUS_VIEW"));
        mockMvc.perform(get(BASE + "/status").header("Authorization", "Bearer " + viewOnlyJwt))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE + "/available").header("Authorization", "Bearer " + viewOnlyJwt))
                .andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/available/rm-1/import").header("Authorization", "Bearer " + viewOnlyJwt))
                .andExpect(status().isForbidden());

        for (String role : List.of("PM", "ADMIN")) {
            String fullJwt = tokenFor(role, Set.of("INTEGRATION_STATUS_VIEW", "SC_RM_IMPORT"));
            mockMvc.perform(get(BASE + "/status").header("Authorization", "Bearer " + fullJwt))
                    .andExpect(status().isOk());
            mockMvc.perform(get(BASE + "/available").header("Authorization", "Bearer " + fullJwt))
                    .andExpect(status().isOk());
            mockMvc.perform(post(BASE + "/available/rm-1/import").header("Authorization", "Bearer " + fullJwt))
                    .andExpect(status().isCreated());
        }
    }
}
