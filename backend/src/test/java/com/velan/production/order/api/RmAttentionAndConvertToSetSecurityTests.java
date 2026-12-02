package com.velan.production.order.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.velan.production.order.internal.application.RmAttentionService;
import com.velan.production.order.internal.application.SizeCardProductService;
import com.velan.production.order.internal.domain.RmAttentionPolicy.ReasonGroup;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RmAttentionStatus;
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
 * 6-role security matrix tests for Phase 18.4 RM attention endpoints and convert-to-set.
 * Written for the Phase 18.6 gate; NOT executed in Phase 18.4.
 */
@SpringBootTest
@ActiveProfiles("test")
class RmAttentionAndConvertToSetSecurityTests {

    private static final String ATT_BASE = "/api/v1/rm-intake/attention";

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
    private RmAttentionService attentionService;

    @MockitoBean
    private SizeCardProductService sizeCardProductService;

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
        UUID id = UUID.randomUUID();
        mockMvc.perform(get(ATT_BASE)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ATT_BASE + "/summary")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ATT_BASE + "/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(ATT_BASE + "/" + id + "/dismiss")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(ATT_BASE + "/" + id + "/resolve")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(ATT_BASE + "/" + id + "/re-evaluate")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/size-cards/" + id + "/products/" + id + "/convert-to-set")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void designerOperatorQcAndManagementAreDeniedAcrossAttentionAndConvertToSet() throws Exception {
        UUID id = UUID.randomUUID();
        for (String role : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            String jwt = tokenFor(role, Set.of("VIEW_APP_DATA"));
            mockMvc.perform(get(ATT_BASE).header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(ATT_BASE + "/summary").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(ATT_BASE + "/" + id).header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(ATT_BASE + "/" + id + "/dismiss")
                            .header("Authorization", "Bearer " + jwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"note\":\"Valid note 1234\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(ATT_BASE + "/" + id + "/resolve")
                            .header("Authorization", "Bearer " + jwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"note\":\"Valid note 1234\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(ATT_BASE + "/" + id + "/re-evaluate")
                            .header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/size-cards/" + id + "/products/" + id + "/convert-to-set")
                            .header("Authorization", "Bearer " + jwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"version\":0}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void adminAndPmPermissionsAreEnforcedCorrectly() throws Exception {
        UUID id = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        RmAttentionDetailResponse dummyDetail = new RmAttentionDetailResponse(
                id, RmAttentionReasonCode.SC_NUMBER_CLASH, ReasonGroup.PRODUCTION_FIXABLE,
                RmAttentionSeverity.ERROR, "rm-1", null, null, "SC-1",
                JsonMapper.builder().build().createObjectNode(), "a".repeat(64),
                RmAttentionStatus.OPEN, Instant.now(), null, null, null,
                true, true, true, null, null);

        when(attentionService.list(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0, 0));
        when(attentionService.getSummary()).thenReturn(new RmAttentionQueueSummaryResponse(0L, Map.of(), Map.of()));
        when(attentionService.getDetail(id)).thenReturn(dummyDetail);
        when(attentionService.dismiss(eq(id), any(), any())).thenReturn(dummyDetail);
        when(attentionService.resolve(eq(id), any(), any())).thenReturn(dummyDetail);
        when(attentionService.reEvaluate(eq(id), any())).thenReturn(dummyDetail);
        when(sizeCardProductService.convertToSet(eq(scId), eq(scProdId), any()))
                .thenReturn(new SizeCardProductResponse(
                        UUID.randomUUID(), scId, UUID.randomUUID(), "SRG hm", 50, 0L, null,
                        Instant.now(), Instant.now()));

        // Read-only INTEGRATION_STATUS_VIEW allows GET, denies POST actions
        String viewOnlyJwt = tokenFor("PM", Set.of("INTEGRATION_STATUS_VIEW"));
        mockMvc.perform(get(ATT_BASE).header("Authorization", "Bearer " + viewOnlyJwt)).andExpect(status().isOk());
        mockMvc.perform(get(ATT_BASE + "/summary").header("Authorization", "Bearer " + viewOnlyJwt)).andExpect(status().isOk());
        mockMvc.perform(get(ATT_BASE + "/" + id).header("Authorization", "Bearer " + viewOnlyJwt)).andExpect(status().isOk());
        mockMvc.perform(post(ATT_BASE + "/" + id + "/dismiss")
                        .header("Authorization", "Bearer " + viewOnlyJwt)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                .andExpect(status().isForbidden());

        // Full ADMIN / PM permissions allow all endpoints
        for (String role : List.of("ADMIN", "PM")) {
            String fullJwt = tokenFor(role, Set.of("INTEGRATION_STATUS_VIEW", "SC_RM_IMPORT", "SC_EDIT"));
            mockMvc.perform(get(ATT_BASE).header("Authorization", "Bearer " + fullJwt)).andExpect(status().isOk());
            mockMvc.perform(post(ATT_BASE + "/" + id + "/dismiss")
                            .header("Authorization", "Bearer " + fullJwt)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                    .andExpect(status().isOk());
            mockMvc.perform(post(ATT_BASE + "/" + id + "/resolve")
                            .header("Authorization", "Bearer " + fullJwt)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Valid note 1234\"}"))
                    .andExpect(status().isOk());
            mockMvc.perform(post(ATT_BASE + "/" + id + "/re-evaluate")
                            .header("Authorization", "Bearer " + fullJwt))
                    .andExpect(status().isOk());
            mockMvc.perform(post("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/convert-to-set")
                            .header("Authorization", "Bearer " + fullJwt)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                    .andExpect(status().isOk());
        }
    }
}
