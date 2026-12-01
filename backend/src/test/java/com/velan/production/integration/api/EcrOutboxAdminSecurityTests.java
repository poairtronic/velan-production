package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.CorrelationIdFilter;
import com.velan.production.shared.error.NotFoundException;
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

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class EcrOutboxAdminSecurityTests {

    private static final String BASE = "/api/v1/admin/integrations/ecr";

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
    private EcrOutboxAdminFacade facade;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(correlationIdFilter, springSecurityFilterChain)
                .build();
    }

    private String tokenFor(UUID userId, String role, Set<String> perms) {
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(perms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(get(BASE + "/status")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/outbox")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE + "/outbox/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(BASE + "/outbox/" + id + "/retry")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(BASE + "/outbox/" + id + "/resolve")).andExpect(status().isUnauthorized());
    }

    @Test
    void nonIntegrationRolesReceive403OnAllEndpoints() throws Exception {
        UUID id = UUID.randomUUID();
        for (String role : List.of("OPERATOR", "QC", "DESIGNER", "MANAGEMENT")) {
            String jwt = tokenFor(UUID.randomUUID(), role, Set.of("VIEW_APP_DATA"));
            mockMvc.perform(get(BASE + "/status").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(BASE + "/outbox").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(BASE + "/outbox/" + id).header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(BASE + "/outbox/" + id + "/retry").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(BASE + "/outbox/" + id + "/resolve").header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void pmCanViewStatusAndOutboxListWithoutPayloadButGets403OnDetailRetryAndResolve() throws Exception {
        UUID id = UUID.randomUUID();
        String pmJwt = tokenFor(UUID.randomUUID(), "PM", Set.of("INTEGRATION_STATUS_VIEW"));

        when(facade.getStatus()).thenReturn(new EcrStatusResponse(
                EcrConnectorMode.DISABLED, false, "PT10S", List.of("PT10S", "PT30S"),
                Map.of("PENDING", 1L), 0L, Instant.now(), 5L, null));
        when(facade.listOutbox(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(
                        List.of(new EcrOutboxEventResponse(
                                id, "QC_EXCEPTION", "exc-1", "DEAD_LETTER", 5, 503,
                                "ECR 503", null, Instant.now(), null, Instant.now(), null)),
                        0, 20, 1, 1));

        String corrId = UUID.randomUUID().toString();
        mockMvc.perform(get(BASE + "/status")
                        .header("Authorization", "Bearer " + pmJwt)
                        .header(CorrelationIdFilter.HEADER_NAME, corrId))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdFilter.HEADER_NAME, corrId))
                .andExpect(jsonPath("$.mode").value("DISABLED"))
                .andExpect(content().string(not(containsString("internalSecret"))))
                .andExpect(content().string(not(containsString("baseUrl"))));

        mockMvc.perform(get(BASE + "/outbox").header("Authorization", "Bearer " + pmJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id.toString()))
                .andExpect(content().string(not(containsString("payloadJson"))));

        mockMvc.perform(get(BASE + "/outbox/" + id).header("Authorization", "Bearer " + pmJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/outbox/" + id + "/retry")
                        .header("Authorization", "Bearer " + pmJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ambiguousConfirmed\":true,\"reason\":\"Verified in ECR\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(BASE + "/outbox/" + id + "/resolve")
                        .header("Authorization", "Bearer " + pmJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportNumber\":\"AGIPL-2026-ERR-00001\",\"reason\":\"Verified in ECR\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanAccessDetailRetryResolveAndErrorEnvelopeMaps409And422And404() throws Exception {
        UUID id = UUID.randomUUID();
        String adminJwt = tokenFor(UUID.randomUUID(), "ADMIN",
                Set.of("INTEGRATION_STATUS_VIEW", "INTEGRATION_SYNC_MANAGE"));

        EcrOutboxDetailResponse detail = new EcrOutboxDetailResponse(
                id, "QC_EXCEPTION", "exc-1", "ECR_EXCEPTION_RAISED", null,
                "PENDING", 0, null, null, null, null,
                Instant.now(), null, Instant.now(), null, "{\"type\":\"REJECTION\"}");
        when(facade.getOutboxDetail(id)).thenReturn(detail);
        when(facade.retryOutboxEvent(eq(id), any(), any(), any())).thenReturn(detail);
        when(facade.resolveOutboxEvent(eq(id), any(), any(), any())).thenReturn(detail);

        mockMvc.perform(get(BASE + "/outbox/" + id).header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payloadJson").value("{\"type\":\"REJECTION\"}"));

        mockMvc.perform(post(BASE + "/outbox/" + id + "/retry")
                        .header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ambiguousConfirmed\":true,\"reason\":\"Confirmed not in ECR\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post(BASE + "/outbox/" + id + "/resolve")
                        .header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportNumber\":\"AGIPL-2026-ERR-00001\",\"reason\":\"Confirmed in ECR\"}"))
                .andExpect(status().isOk());

        // 409 Conflict
        when(facade.retryOutboxEvent(eq(id), any(), any(), any()))
                .thenThrow(new ConflictException("Invalid state"));
        mockMvc.perform(post(BASE + "/outbox/" + id + "/retry")
                        .header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ambiguousConfirmed\":true,\"reason\":\"Confirmed not in ECR\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ERR_CONFLICT"));

        // 422 BusinessRuleException
        when(facade.resolveOutboxEvent(eq(id), any(), any(), any()))
                .thenThrow(new BusinessRuleException("Bad reportNumber"));
        mockMvc.perform(post(BASE + "/outbox/" + id + "/resolve")
                        .header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportNumber\":\"BAD\",\"reason\":\"Confirmed in ECR\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ERR_BUSINESS_RULE"));

        // 404 NotFoundException
        UUID missing = UUID.randomUUID();
        when(facade.getOutboxDetail(missing)).thenThrow(new NotFoundException("Not found"));
        mockMvc.perform(get(BASE + "/outbox/" + missing).header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ERR_NOT_FOUND"));
    }
}

