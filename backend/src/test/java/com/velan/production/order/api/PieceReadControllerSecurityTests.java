package com.velan.production.order.api;

import com.velan.production.order.internal.application.PieceReadService;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class PieceReadControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private PieceReadService pieceReadService;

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
        mockMvc.perform(get("/api/v1/size-cards/" + id + "/products/" + id + "/pieces"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/pieces/" + id))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/size-cards/" + id + "/pieces/summary"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void requiresScStatusViewPermission() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        Instant now = Instant.now();

        when(pieceReadService.listProductPieces(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 50, 0L, 0));
        when(pieceReadService.getPieceDetail(any()))
                .thenReturn(new PieceDetailResponse(
                        pieceId, 1, "SC-1/Body/001", "AWAITING_MATERIAL", false, 0L,
                        scId, "SC-1", scProdId, "Body", now, now, List.of()));
        when(pieceReadService.getSizeCardPiecesSummary(any()))
                .thenReturn(new SizeCardPiecesSummaryResponse(scId, List.of()));

        String allowedToken = token("OPERATOR", Set.of("SC_STATUS_VIEW"));
        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/pieces")
                        .header("Authorization", "Bearer " + allowedToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/pieces/" + pieceId)
                        .header("Authorization", "Bearer " + allowedToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/pieces/summary")
                        .header("Authorization", "Bearer " + allowedToken))
                .andExpect(status().isOk());

        String deniedToken = token("OPERATOR", Set.of("PLANNING_VIEW"));
        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/products/" + scProdId + "/pieces")
                        .header("Authorization", "Bearer " + deniedToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/pieces/" + pieceId)
                        .header("Authorization", "Bearer " + deniedToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/size-cards/" + scId + "/pieces/summary")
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
