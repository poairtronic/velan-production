package com.velan.production.order.api;

import com.velan.production.order.internal.application.PurchaseOrderService;
import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class SizeCardLifecycleSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private SizeCardService sizeCardService;

    @MockitoBean
    private PurchaseOrderService purchaseOrderService;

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
        mockMvc.perform(get("/api/v1/size-cards/" + id + "/start-readiness")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/size-cards/" + id + "/start").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0}")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/size-cards/" + id + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Valid cancel reason\",\"version\":0}")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/purchase-orders/" + id + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Valid cancel reason\",\"version\":0}")).andExpect(status().isUnauthorized());
    }

    @Test
    void permissionMatrixEnforcedAcrossAllSixRoles() throws Exception {
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        Instant now = Instant.now();

        when(sizeCardService.getStartReadiness(any())).thenReturn(new SizeCardStartReadinessResponse(
                scId, "SC-1", ScStatus.DRAFT_INTAKE, true, List.of(), List.of()));
        when(sizeCardService.startProduction(any(), any())).thenReturn(new SizeCardDetailResponse(
                scId, "SC-1", poId, "PO-1", IntakeSource.MANUAL, ScStatus.ACTIVE,
                null, null, null, null, 1L, UUID.randomUUID(), now, now, List.of()));
        when(sizeCardService.cancel(any(), any())).thenReturn(new SizeCardDetailResponse(
                scId, "SC-1", poId, "PO-1", IntakeSource.MANUAL, ScStatus.CANCELLED,
                null, "Customer cancelled order", UUID.randomUUID(), now, 1L, UUID.randomUUID(), now, now, List.of()));
        when(purchaseOrderService.cancel(any(), any())).thenReturn(new PurchaseOrderDetailResponse(
                poId, "PO-1", IntakeSource.MANUAL, null, PurchaseOrderStatus.CANCELLED,
                "Customer cancelled order", UUID.randomUUID(), now, 0L, 1L, UUID.randomUUID(), now, now, List.of()));

        // ADMIN: readiness 200, start 403, cancel 200
        String adminToken = token("ADMIN", Set.of("SC_STATUS_VIEW", "RECORD_CANCEL_DELETE"));
        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/start-readiness").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/size-cards/" + scId + "/start").header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/size-cards/" + scId + "/cancel").header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Customer cancelled order\",\"version\":0}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/purchase-orders/" + poId + "/cancel").header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Customer cancelled order\",\"version\":0}"))
                .andExpect(status().isOk());

        // PM: readiness 200, start 200, cancel 403
        String pmToken = token("PM", Set.of("SC_STATUS_VIEW", "SC_START"));
        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/start-readiness").header("Authorization", "Bearer " + pmToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/size-cards/" + scId + "/start").header("Authorization", "Bearer " + pmToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/size-cards/" + scId + "/cancel").header("Authorization", "Bearer " + pmToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Customer cancelled order\",\"version\":0}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/purchase-orders/" + poId + "/cancel").header("Authorization", "Bearer " + pmToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Customer cancelled order\",\"version\":0}"))
                .andExpect(status().isForbidden());

        // DESIGNER, OPERATOR, QC, MANAGEMENT: readiness 200, start 403, cancel 403
        for (String role : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            String t = token(role, Set.of("SC_STATUS_VIEW"));
            mockMvc.perform(get("/api/v1/size-cards/" + scId + "/start-readiness").header("Authorization", "Bearer " + t))
                    .andExpect(status().isOk());
            mockMvc.perform(post("/api/v1/size-cards/" + scId + "/start").header("Authorization", "Bearer " + t)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/size-cards/" + scId + "/cancel").header("Authorization", "Bearer " + t)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Customer cancelled order\",\"version\":0}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/purchase-orders/" + poId + "/cancel").header("Authorization", "Bearer " + t)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Customer cancelled order\",\"version\":0}"))
                    .andExpect(status().isForbidden());
        }
    }

    private String token(String role, Set<String> rolePerms) {
        UUID userId = UUID.randomUUID();
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(rolePerms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
