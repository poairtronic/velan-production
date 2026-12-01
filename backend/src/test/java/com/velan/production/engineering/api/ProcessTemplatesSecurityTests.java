package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ProcessTemplateService;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class ProcessTemplatesSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private PermissionRepository permissionRepository;

    @MockitoBean
    private ProcessTemplateService templateService;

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
        UUID stepId = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/process-templates")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/process-templates/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/process-templates").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"T1\",\"name\":\"T1\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/process-templates/" + id + "/deactivate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0}")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/process-templates/" + id + "/steps/" + stepId + "?version=0"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void viewOnlyRolesCanReadAndAreDeniedAllWritesAndDeactivate() throws Exception {
        UUID id = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        stubReads(id);

        for (String role : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
            String token = mockUser(UUID.randomUUID(), role, Set.of("TEMPLATE_VIEW"));

            mockMvc.perform(get("/api/v1/process-templates").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/v1/process-templates/" + id).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());

            mockMvc.perform(post("/api/v1/process-templates").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"code\":\"T1\",\"name\":\"T1\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(put("/api/v1/process-templates/" + id).header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"version\":0,\"name\":\"T1\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/process-templates/" + id + "/activate")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"version\":0}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/v1/process-templates/" + id + "/deactivate")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"version\":0}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(delete("/api/v1/process-templates/" + id + "/steps/" + stepId + "?version=0")
                    .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void pmCanCreateEditAndManageStepsButCannotDeactivate() throws Exception {
        UUID id = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        stubReads(id);
        stubWrites(id);

        String pmToken = mockUser(UUID.randomUUID(), "PM", Set.of("TEMPLATE_VIEW", "TEMPLATE_MANAGE"));

        mockMvc.perform(post("/api/v1/process-templates").header("Authorization", "Bearer " + pmToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"T1\",\"name\":\"T1\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/process-templates/" + id).header("Authorization", "Bearer " + pmToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"name\":\"T1\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/process-templates/" + id + "/activate")
                .header("Authorization", "Bearer " + pmToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/process-templates/" + id + "/steps")
                .header("Authorization", "Bearer " + pmToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"operationId\":\"" + opId + "\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(put("/api/v1/process-templates/" + id + "/steps")
                .header("Authorization", "Bearer " + pmToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"operationIds\":[\"" + opId + "\"]}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/process-templates/" + id + "/steps/reorder")
                .header("Authorization", "Bearer " + pmToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"stepIds\":[\"" + stepId + "\"]}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/process-templates/" + id + "/steps/" + stepId)
                .header("Authorization", "Bearer " + pmToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"operationId\":\"" + opId + "\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/process-templates/" + id + "/steps/" + stepId + "?version=0")
                .header("Authorization", "Bearer " + pmToken))
                .andExpect(status().isOk());

        // PM cannot deactivate
        mockMvc.perform(post("/api/v1/process-templates/" + id + "/deactivate")
                .header("Authorization", "Bearer " + pmToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanDeactivateAndHardDeleteOnTemplateReturns405() throws Exception {
        UUID id = UUID.randomUUID();
        stubWrites(id);
        String adminToken = mockUser(
                UUID.randomUUID(),
                "ADMIN",
                Set.of("TEMPLATE_VIEW", "TEMPLATE_MANAGE", "TEMPLATE_DEACTIVATE"));

        mockMvc.perform(post("/api/v1/process-templates/" + id + "/deactivate")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/process-templates/" + id + "/reactivate")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":2}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/process-templates/" + id + "/clone")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"T1 Clone\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/process-templates/" + id + "/startability")
                .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/process-templates/" + id + "/usage")
                .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/process-templates/" + id)
                .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isMethodNotAllowed());
    }

    private void stubReads(UUID id) {
        when(templateService.list(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0));
        when(templateService.getById(id)).thenReturn(detail(id));
        when(templateService.checkStartability(id)).thenReturn(
                new TemplateStartabilityResponse(id, ProcessTemplateStatus.ACTIVE, true, false, 1L, List.of()));
        when(templateService.getUsage(any(), any(), any())).thenReturn(
                new TemplateUsageResponse(id, 0L, Map.of(), new PageQuery.PageResult<>(List.of(), 0, 20, 0L, 0)));
    }

    private void stubWrites(UUID id) {
        ProcessTemplateDetailResponse detail = detail(id);
        when(templateService.create(any())).thenReturn(detail);
        when(templateService.update(any(), any())).thenReturn(detail);
        when(templateService.activate(any(), any())).thenReturn(detail);
        when(templateService.deactivate(any(), any())).thenReturn(detail);
        when(templateService.reactivate(any(), any())).thenReturn(detail);
        when(templateService.cloneTemplate(any(), any())).thenReturn(detail);
        when(templateService.addStep(any(), any())).thenReturn(detail);
        when(templateService.replaceSteps(any(), any())).thenReturn(detail);
        when(templateService.reorderSteps(any(), any())).thenReturn(detail);
        when(templateService.replaceStepOperation(any(), any(), any())).thenReturn(detail);
        when(templateService.removeStep(any(), any(), anyLong())).thenReturn(detail);
    }

    private static ProcessTemplateDetailResponse detail(UUID id) {
        Instant now = Instant.now();
        return new ProcessTemplateDetailResponse(
                id, "T1", "T1", null, ProcessTemplateStatus.DRAFT, false, 0L, 0L, 0L, false, List.of(), now, now);
    }

    private String mockUser(UUID userId, String role, Set<String> permissions) {
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.mustChangePassword(userId)).thenReturn(false);
        when(permissionRepository.passwordChangedAt(userId)).thenReturn(Optional.empty());
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(permissions);
        return jwtService.issueAccessToken(userId, "EMP-" + role, List.of(role));
    }
}
