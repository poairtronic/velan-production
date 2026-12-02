package com.velan.production.order.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.velan.production.order.internal.application.RmRevisionQueryService;
import com.velan.production.order.internal.domain.RmRevisionSource;
import com.velan.production.order.internal.domain.RmRevisionStatus;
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
import org.springframework.http.MediaType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * 6-role security matrix tests for Phase 18.5 Size Card RM revision history &amp; acknowledge/dismiss endpoints.
 * Written for the Phase 18.6 gate; NOT executed in Phase 18.5.
 */
@SpringBootTest
@ActiveProfiles("test")
class RmRevisionControllerSecurityTests {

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
    private RmRevisionQueryService revisionQueryService;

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
        UUID scId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();
        String base = "/api/v1/size-cards/" + scId + "/rm-revisions";

        mockMvc.perform(get(base)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(base + "/" + revId)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(base + "/" + revId + "/acknowledge")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(base + "/" + revId + "/dismiss")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void designerOperatorQcAndManagementAreDenied() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();
        String base = "/api/v1/size-cards/" + scId + "/rm-revisions";

        for (String role : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            String jwt = tokenFor(role, Set.of("VIEW_APP_DATA"));
            mockMvc.perform(get(base).header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(base + "/" + revId).header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(base + "/" + revId + "/acknowledge")
                            .header("Authorization", "Bearer " + jwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"note\":\"Valid note 1234\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(base + "/" + revId + "/dismiss")
                            .header("Authorization", "Bearer " + jwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"note\":\"Valid note 1234\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void pmAndAdminPermissionsEnforcedCorrectly() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();
        String base = "/api/v1/size-cards/" + scId + "/rm-revisions";

        RmRevisionDetailResponse detail = new RmRevisionDetailResponse(
                revId, scId, 1, "Post-start revision", 2L,
                RmRevisionSource.RM, RmRevisionStatus.PROPOSED,
                JsonMapper.builder().build().createObjectNode(),
                new RmAttentionSummaryResponse.ActorSummary(UUID.randomUUID(), "SYSTEM", "System"),
                Instant.now(), null, null);

        when(revisionQueryService.list(eq(scId), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0, 0));
        when(revisionQueryService.getDetail(scId, revId)).thenReturn(detail);
        when(revisionQueryService.acknowledge(eq(scId), eq(revId), any(), any())).thenReturn(detail);
        when(revisionQueryService.dismiss(eq(scId), eq(revId), any(), any())).thenReturn(detail);

        String viewOnlyJwt = tokenFor("PM", Set.of("INTEGRATION_STATUS_VIEW"));
        mockMvc.perform(get(base).header("Authorization", "Bearer " + viewOnlyJwt)).andExpect(status().isOk());
        mockMvc.perform(get(base + "/" + revId).header("Authorization", "Bearer " + viewOnlyJwt))
                .andExpect(status().isOk());
        mockMvc.perform(post(base + "/" + revId + "/acknowledge")
                        .header("Authorization", "Bearer " + viewOnlyJwt)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(base + "/" + revId + "/dismiss")
                        .header("Authorization", "Bearer " + viewOnlyJwt)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                .andExpect(status().isForbidden());

        for (String role : List.of("PM", "ADMIN")) {
            String fullJwt = tokenFor(role, Set.of("INTEGRATION_STATUS_VIEW", "SC_RM_IMPORT"));
            mockMvc.perform(get(base).header("Authorization", "Bearer " + fullJwt)).andExpect(status().isOk());
            mockMvc.perform(get(base + "/" + revId).header("Authorization", "Bearer " + fullJwt))
                    .andExpect(status().isOk());
            mockMvc.perform(post(base + "/" + revId + "/acknowledge")
                            .header("Authorization", "Bearer " + fullJwt)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                    .andExpect(status().isOk());
            mockMvc.perform(post(base + "/" + revId + "/dismiss")
                            .header("Authorization", "Bearer " + fullJwt)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                    .andExpect(status().isOk());
        }
    }
}
