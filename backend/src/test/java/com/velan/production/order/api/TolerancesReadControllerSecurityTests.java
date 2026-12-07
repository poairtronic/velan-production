package com.velan.production.order.api;

import com.velan.production.order.internal.application.TolerancesReadService;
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
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class TolerancesReadControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private TolerancesReadService tolerancesReadService;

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
        mockMvc.perform(get("/api/v1/size-cards/" + id + "/products/" + id + "/tolerances"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/piece-operations/" + id + "/tolerances"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void requiresScStatusViewPermission() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        UUID pieceOpId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();

        when(tolerancesReadService.getProductTolerances(any(), any()))
                .thenReturn(new ProductTolerancesResponse(scProdId, "Body", 10, "COMPLETED", 0, List.of()));
        when(tolerancesReadService.getPieceOperationTolerances(any()))
                .thenReturn(new PieceOperationTolerancesResponse(
                        pieceOpId, pieceId, "SC-1/Body/001", scProdId, 1, "OP-1", "Turn", List.of()));

        for (String role : List.of("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            String allowedToken = token(role, Set.of("SC_STATUS_VIEW"));
            mockMvc.perform(get("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/tolerances")
                            .header("Authorization", "Bearer " + allowedToken))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/v1/piece-operations/" + pieceOpId + "/tolerances")
                            .header("Authorization", "Bearer " + allowedToken))
                    .andExpect(status().isOk());
        }

        String deniedToken = token("OPERATOR", Set.of("PLANNING_VIEW"));
        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/tolerances")
                        .header("Authorization", "Bearer " + deniedToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/piece-operations/" + pieceOpId + "/tolerances")
                        .header("Authorization", "Bearer " + deniedToken))
                .andExpect(status().isForbidden());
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
