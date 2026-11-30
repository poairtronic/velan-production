package com.velan.production.engineering.api;

import com.velan.production.execution.api.MachineResponse;
import com.velan.production.execution.internal.application.MachineService;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.JwtService;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.vendor.api.VendorResponse;
import com.velan.production.vendor.internal.application.VendorService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class MachinesAndVendorsSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private MachineService machineService;

    @MockitoBean
    private VendorService vendorService;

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
        mockMvc.perform(get("/api/v1/machines")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/machines/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/vendors")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/vendors/" + id)).andExpect(status().isUnauthorized());
    }

    @Test
    void viewPermissionAllowsReadsAndDeniesWritesWith403() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        String token = mockUser(userId, "MANAGEMENT", Set.of("MASTER_DATA_VIEW"));

        when(machineService.list(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(machineService.getById(id)).thenReturn(new MachineResponse(
                id, "M1", "Lathe", secId, "Turning", true, 0L, Instant.now(), Instant.now()));
        when(vendorService.list(any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(vendorService.getById(id)).thenReturn(new VendorResponse(
                id, "V1", "Vendor", true, 0L, Instant.now(), Instant.now()));

        mockMvc.perform(get("/api/v1/machines").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/machines/" + id).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/vendors").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/vendors/" + id).header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/machines").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"M1\",\"name\":\"Lathe\",\"sectionId\":\"" + secId + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/vendors").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"V1\",\"name\":\"Vendor\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void managePermissionAllowsWritesAndDeleteIs405() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        String token = mockUser(adminId, "ADMIN", Set.of("MASTER_DATA_VIEW", "MASTER_DATA_MANAGE"));

        when(machineService.create(any())).thenReturn(new MachineResponse(
                id, "M1", "Lathe", secId, "Turning", true, 0L, Instant.now(), Instant.now()));
        when(vendorService.create(any())).thenReturn(new VendorResponse(
                id, "V1", "Vendor", true, 0L, Instant.now(), Instant.now()));

        mockMvc.perform(post("/api/v1/machines").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"M1\",\"name\":\"Lathe\",\"sectionId\":\"" + secId + "\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/machines/" + id).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Lathe 2\",\"sectionId\":\"" + secId + "\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/v1/machines/" + id + "/status").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/vendors").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"V1\",\"name\":\"Vendor\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/vendors/" + id).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Vendor 2\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/v1/vendors/" + id + "/status").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/machines/" + id).header("Authorization", "Bearer " + token))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(delete("/api/v1/vendors/" + id).header("Authorization", "Bearer " + token))
                .andExpect(status().isMethodNotAllowed());
    }

    private String mockUser(UUID userId, String role, Set<String> perms) {
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(perms);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
