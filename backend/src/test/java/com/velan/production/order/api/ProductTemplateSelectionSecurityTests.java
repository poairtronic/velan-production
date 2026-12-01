package com.velan.production.order.api;

import com.velan.production.engineering.api.TemplateSelectionService;
import com.velan.production.order.internal.application.ProductTemplateSelectionService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class ProductTemplateSelectionSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private ProductTemplateSelectionService selectionService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/selectable-templates"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/template")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":\"" + tplId + "\",\"version\":0}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void permissionMatrixEnforcedAndAdminOverrideWorks() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        Instant now = Instant.now();

        when(selectionService.listSelectableTemplates(any(), any())).thenReturn(List.of(
                new TemplateSelectionService.SelectableTemplateSummary(tplId, "T1", "Tpl 1", null, 1L, List.of())));
        when(selectionService.selectTemplate(any(), any(), any())).thenReturn(
                new ProductTemplateSelectionResponse(
                        scProdId, scId, UUID.randomUUID(), "APG", 10, 1L,
                        new SelectedTemplateSummary(tplId, "T1", "Tpl 1", 1L),
                        List.of(), now, now));

        // DESIGNER and PM: FLOW_SELECT granted -> 200
        for (String role : List.of("DESIGNER", "PM")) {
            String token = token(role, Set.of("FLOW_SELECT"), Map.of());
            assertAllowed(token, scId, scProdId, tplId);
        }

        // ADMIN, OPERATOR, QC, MANAGEMENT: no FLOW_SELECT -> 403
        for (String role : List.of("ADMIN", "OPERATOR", "QC", "MANAGEMENT")) {
            String token = token(role, Set.of("SC_STATUS_VIEW"), Map.of());
            assertDenied(token, scId, scProdId, tplId);
        }

        // ADMIN with explicit ALLOW override for FLOW_SELECT -> 200
        String adminOverrideToken = token("ADMIN", Set.of("SC_STATUS_VIEW"), Map.of("FLOW_SELECT", "ALLOW"));
        assertAllowed(adminOverrideToken, scId, scProdId, tplId);
    }

    private void assertAllowed(String token, UUID scId, UUID scProdId, UUID tplId) throws Exception {
        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/selectable-templates")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/template")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":\"" + tplId + "\",\"version\":0}"))
                .andExpect(status().isOk());
    }

    private void assertDenied(String token, UUID scId, UUID scProdId, UUID tplId) throws Exception {
        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/selectable-templates")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/template")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":\"" + tplId + "\",\"version\":0}"))
                .andExpect(status().isForbidden());
    }

    private String token(String role, Set<String> rolePerms, Map<String, String> overrides) {
        UUID userId = UUID.randomUUID();
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(overrides);
        when(permissionRepository.findRolePermissions(userId)).thenReturn(rolePerms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
