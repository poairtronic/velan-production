package com.velan.production.order.api;

import com.velan.production.order.internal.application.PurchaseOrderService;
import com.velan.production.order.internal.application.SizeCardProductService;
import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.JwtService;
import com.velan.production.shared.security.PermissionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
class OrderIntakeSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private PurchaseOrderService purchaseOrderService;

    @MockitoBean
    private SizeCardService sizeCardService;

    @MockitoBean
    private SizeCardProductService sizeCardProductService;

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
        UUID prodId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/purchase-orders").contentType(MediaType.APPLICATION_JSON)
                .content("{\"poNumber\":\"PO-1\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/purchase-orders")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/purchase-orders/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/size-cards").contentType(MediaType.APPLICATION_JSON)
                .content("{\"scNumber\":\"SC-1\",\"poId\":\"" + id + "\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/size-cards")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/size-cards/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/size-cards/" + id + "/products").contentType(MediaType.APPLICATION_JSON)
                .content("{\"productName\":\"APG\",\"quantity\":5}")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/size-cards/" + id + "/products/" + prodId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"productName\":\"APG\",\"quantity\":5,\"version\":0}")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/size-cards/" + id + "/products/" + prodId + "?version=0"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/products/resolve?name=APG")).andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/products/" + prodId + "/extension")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isExtension\":true}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void permissionMatrixEnforcedAcrossAllSixRoles() throws Exception {
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        Instant now = Instant.now();

        when(purchaseOrderService.createManual(any())).thenReturn(new PurchaseOrderDetailResponse(
                poId, "PO-1", IntakeSource.MANUAL, null, PurchaseOrderStatus.ACTIVE,
                null, null, null, 0L, 0L, UUID.randomUUID(), now, now, List.of()));
        when(purchaseOrderService.list(any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0, 0));
        when(purchaseOrderService.getDetail(any())).thenReturn(new PurchaseOrderDetailResponse(
                poId, "PO-1", IntakeSource.MANUAL, null, PurchaseOrderStatus.ACTIVE,
                null, null, null, 0L, 0L, UUID.randomUUID(), now, now, List.of()));

        when(sizeCardService.createManual(any())).thenReturn(new SizeCardDetailResponse(
                scId, "SC-1", poId, "PO-1", IntakeSource.MANUAL, ScStatus.DRAFT_INTAKE,
                null, null, null, null, 0L, UUID.randomUUID(), now, now, List.of()));
        when(sizeCardService.list(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0, 0));
        when(sizeCardService.getDetail(any())).thenReturn(new SizeCardDetailResponse(
                scId, "SC-1", poId, "PO-1", IntakeSource.MANUAL, ScStatus.DRAFT_INTAKE,
                null, null, null, null, 0L, UUID.randomUUID(), now, now, List.of()));

        SizeCardProductResponse prodResp = new SizeCardProductResponse(
                scProdId, scId, UUID.randomUUID(), "APG", 10, 0L, null, now, now);
        when(sizeCardProductService.addProduct(any(), any())).thenReturn(prodResp);
        when(sizeCardProductService.updateProduct(any(), any(), any())).thenReturn(prodResp);
        when(sizeCardProductService.resolveProduct(any())).thenReturn(
                new ProductResolveResponse(false, null, null, false, "apg"));
        when(sizeCardProductService.updateProductExtension(any(), any())).thenReturn(
                new ProductExtensionResponse(scProdId, "APG", true, true, now));

        // 1. ADMIN & PM: create, view, edit all allowed
        for (String role : List.of("ADMIN", "PM")) {
            String token = tokenWithPerms(role, Set.of("SC_MANUAL_EXCEL_INTAKE", "SC_EDIT", "SC_STATUS_VIEW"));
            assertCreateAllowed(token, poId);
            assertViewAllowed(token, poId, scId);
            assertEditAllowed(token, scId, scProdId);
        }

        // 2. DESIGNER: create & view allowed, edit DENIED (403)
        String designerToken = tokenWithPerms("DESIGNER", Set.of("SC_MANUAL_EXCEL_INTAKE", "SC_STATUS_VIEW"));
        assertCreateAllowed(designerToken, poId);
        assertViewAllowed(designerToken, poId, scId);
        assertEditDenied(designerToken, scId, scProdId);

        // 3. OPERATOR, QC, MANAGEMENT: view allowed, create & edit DENIED (403)
        for (String role : List.of("OPERATOR", "QC", "MANAGEMENT")) {
            String token = tokenWithPerms(role, Set.of("SC_STATUS_VIEW"));
            assertViewAllowed(token, poId, scId);
            assertCreateDenied(token, poId);
            assertEditDenied(token, scId, scProdId);
        }
    }

    @Test
    void validationErrorsReturn400ForInvalidQuantityAndBlankNumbers() throws Exception {
        String token = tokenWithPerms("PM", Set.of("SC_MANUAL_EXCEL_INTAKE", "SC_EDIT", "SC_STATUS_VIEW"));
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/purchase-orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"poNumber\":\"   \"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/size-cards/" + scId + "/products")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productName\":\"APG\",\"quantity\":0}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/size-cards/" + scId + "/products")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productName\":\"APG\",\"quantity\":151}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/size-cards")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scNumber\":\"SC-1\",\"poId\":\"" + poId + "\",\"products\":[{\"productName\":\"APG\",\"quantity\":151}]}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/v1/products/" + UUID.randomUUID() + "/extension")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    private void assertCreateAllowed(String token, UUID poId) throws Exception {
        mockMvc.perform(post("/api/v1/purchase-orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"poNumber\":\"PO-1\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/size-cards")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scNumber\":\"SC-1\",\"poId\":\"" + poId + "\"}"))
                .andExpect(status().isCreated());
    }

    private void assertCreateDenied(String token, UUID poId) throws Exception {
        mockMvc.perform(post("/api/v1/purchase-orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"poNumber\":\"PO-1\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/size-cards")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scNumber\":\"SC-1\",\"poId\":\"" + poId + "\"}"))
                .andExpect(status().isForbidden());
    }

    private void assertViewAllowed(String token, UUID poId, UUID scId) throws Exception {
        mockMvc.perform(get("/api/v1/purchase-orders").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/purchase-orders/" + poId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/size-cards").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/size-cards/" + scId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/products/resolve?name=APG").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private void assertEditAllowed(String token, UUID scId, UUID scProdId) throws Exception {
        mockMvc.perform(post("/api/v1/size-cards/" + scId + "/products")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productName\":\"APG\",\"quantity\":10}"))
                .andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/size-cards/" + scId + "/products/" + scProdId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productName\":\"APG\",\"quantity\":12,\"version\":0}"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/size-cards/" + scId + "/products/" + scProdId + "?version=0")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        mockMvc.perform(patch("/api/v1/products/" + scProdId + "/extension")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isExtension\":true}"))
                .andExpect(status().isOk());
    }

    private void assertEditDenied(String token, UUID scId, UUID scProdId) throws Exception {
        mockMvc.perform(post("/api/v1/size-cards/" + scId + "/products")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productName\":\"APG\",\"quantity\":10}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/size-cards/" + scId + "/products/" + scProdId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productName\":\"APG\",\"quantity\":12,\"version\":0}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/size-cards/" + scId + "/products/" + scProdId + "?version=0")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/products/" + scProdId + "/extension")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"isExtension\":true}"))
                .andExpect(status().isForbidden());
    }

    private String tokenWithPerms(String role, Set<String> perms) {
        UUID userId = UUID.randomUUID();
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(java.util.Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(perms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
