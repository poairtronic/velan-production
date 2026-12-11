package com.velan.production.execution.api;

import com.velan.production.execution.api.OperationControlDtos.BypassRequest;
import com.velan.production.execution.api.OperationControlDtos.ReopenRequest;
import com.velan.production.execution.internal.application.OperationAddService;
import com.velan.production.execution.internal.application.OperationBypassService;
import com.velan.production.execution.internal.application.OperationReopenService;
import com.velan.production.execution.internal.application.OperationResequenceService;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlRepository;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlType;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OperationControlControllerTests {

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String VALID_REASON = "Valid PM reason exceeding ten chars";

    private OperationControlRepository repository;
    private IdempotencyService idempotencyService;
    private PermissionRepository permissionRepository;
    private MockMvc mockMvc;
    private AuthenticatedUser currentActor;
    private JsonMapper jsonMapper;

    @BeforeEach
    void setUp() {
        repository = mock(OperationControlRepository.class);
        AuditService auditService = mock(AuditService.class);
        idempotencyService = mock(IdempotencyService.class);
        permissionRepository = mock(PermissionRepository.class);
        jsonMapper = JsonMapper.builder().build();

        PermissionService permissionService = new PermissionService(permissionRepository);
        setActor(UUID.randomUUID(), "pm@velan.test", "PM", Map.of(), Set.of("OPERATION_CONTROL"));

        OperationBypassService bypassService = new OperationBypassService(
                repository, auditService, null, permissionService, idempotencyService, jsonMapper, FIXED_CLOCK);
        OperationReopenService reopenService = new OperationReopenService(
                repository, auditService, permissionService, idempotencyService, jsonMapper, FIXED_CLOCK);
        OperationAddService addService = new OperationAddService(
                repository, auditService, permissionService, idempotencyService, jsonMapper, FIXED_CLOCK);
        OperationResequenceService resequenceService = new OperationResequenceService(
                repository, auditService, permissionService, idempotencyService, jsonMapper, FIXED_CLOCK);

        HandlerMethodArgumentResolver authResolver = new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return AuthenticatedUser.class.isAssignableFrom(parameter.getParameterType());
            }

            @Override
            public Object resolveArgument(
                    MethodParameter parameter,
                    ModelAndViewContainer mavContainer,
                    NativeWebRequest webRequest,
                    WebDataBinderFactory binderFactory) {
                return currentActor;
            }
        };

        OperationControlController controller = new OperationControlController(
                bypassService, reopenService, addService, resequenceService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(authResolver)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private void setActor(
            UUID userId,
            String email,
            String role,
            Map<String, String> overrides,
            Set<String> rolePerms) {
        currentActor = new AuthenticatedUser(userId, email, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(currentActor, null, List.of()));
        when(permissionRepository.findUserOverrides(userId)).thenReturn(overrides);
        when(permissionRepository.findRolePermissions(userId)).thenReturn(rolePerms);
    }

    @Test
    void allEndpointsDeclareOperationControlPreAuthorize() throws NoSuchMethodException {
        assertPreAuthorize("bypass", String.class, BypassRequest.class, AuthenticatedUser.class);
        assertPreAuthorize("reopen", String.class, ReopenRequest.class, AuthenticatedUser.class);
        assertPreAuthorize("add", String.class, OperationControlDtos.AddOperationRequest.class, AuthenticatedUser.class);
        assertPreAuthorize("resequence", UUID.class, String.class,
                OperationControlDtos.ResequenceRequest.class, AuthenticatedUser.class);
    }

    @Test
    void pmReturns200AcrossAllFourEndpoints() throws Exception {
        UUID id1 = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();

        when(idempotencyService.begin(anyString(), anyString())).thenReturn(Optional.empty());
        when(repository.bypassWithContext(any(), any(), any())).thenReturn(outcome(OperationControlType.BYPASS, scId, id1));
        when(repository.reopenWithContext(any(), any(), any())).thenReturn(outcome(OperationControlType.REOPEN, scId, id1));
        when(repository.addOperationWithContext(any(), any(), any())).thenReturn(outcome(OperationControlType.ADD, scId, id1));
        when(repository.resequenceWithContext(any(), any(), any())).thenReturn(outcome(OperationControlType.RESEQUENCE, scId, id1));

        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-bp-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "%s" }
                                """.formatted(id1, VALID_REASON)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.controlType").value("BYPASS"))
                .andExpect(jsonPath("$.affectedPieceCount").value(1));

        mockMvc.perform(post("/api/v1/operations/reopen")
                        .header("Idempotency-Key", "k-ro-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "%s" }
                                """.formatted(id1, VALID_REASON)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.controlType").value("REOPEN"));

        mockMvc.perform(post("/api/v1/operations/add")
                        .header("Idempotency-Key", "k-add-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "insertPosition": 1, "masterOperationId": "%s", "reason": "%s" }
                                """.formatted(id1, UUID.randomUUID(), VALID_REASON)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.controlType").value("ADD"));

        mockMvc.perform(put("/api/v1/sc-products/{scProductId}/operation-sequence", prodId)
                        .header("Idempotency-Key", "k-req-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "orderedStepIds": ["%s", "%s"], "reason": "%s" }
                                """.formatted(id1, UUID.randomUUID(), VALID_REASON)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.controlType").value("RESEQUENCE"));
    }

    @Test
    void nonPmRolesReturn403AcrossAllEndpoints() throws Exception {
        for (String role : List.of("OPERATOR", "QC", "MANAGEMENT", "DESIGNER")) {
            setActor(UUID.randomUUID(), role.toLowerCase() + "@velan.test", role, Map.of(), Set.of("SC_STATUS_VIEW"));
            assertAllEndpointsStatus(status().isForbidden());
        }
    }

    @Test
    void adminWithoutOverrideReturns403AndWithAllowOverrideReturns200() throws Exception {
        UUID adminId = UUID.randomUUID();
        setActor(adminId, "admin@velan.test", "ADMIN", Map.of(), Set.of("USER_LIFECYCLE_MANAGE"));
        assertAllEndpointsStatus(status().isForbidden());

        setActor(adminId, "admin@velan.test", "ADMIN",
                Map.of("OPERATION_CONTROL", "ALLOW"), Set.of("USER_LIFECYCLE_MANAGE"));
        UUID id1 = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        when(idempotencyService.begin(anyString(), anyString())).thenReturn(Optional.empty());
        when(repository.bypassWithContext(any(), any(), any())).thenReturn(outcome(OperationControlType.BYPASS, scId, id1));

        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-adm-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "%s" }
                                """.formatted(id1, VALID_REASON)))
                .andExpect(status().isOk());
    }

    @Test
    void missingIdempotencyKeyReturns422() throws Exception {
        UUID id1 = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/operations/bypass")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "%s" }
                                """.formatted(id1, VALID_REASON)))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void idempotentReplayReturnsStoredResponseWithoutSecondWrite() throws Exception {
        UUID id1 = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        OperationControlResult stored = new OperationControlResult(
                OperationControlType.BYPASS, List.of(id1), List.of(id1), List.of(), List.of());
        String storedJson = jsonMapper.writeValueAsString(stored);

        when(idempotencyService.begin(anyString(), anyString()))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(storedJson));
        when(repository.bypassWithContext(any(), any(), any())).thenReturn(outcome(OperationControlType.BYPASS, scId, id1));

        String body = """
                { "pieceIds": ["%s"], "reason": "%s" }
                """.formatted(id1, VALID_REASON);

        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-rep-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-rep-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.affectedPieceCount").value(1));

        verify(repository, times(1)).bypassWithContext(any(), any(), any());
    }

    @Test
    void sameIdempotencyKeyWithDifferentBodyReturns409() throws Exception {
        when(idempotencyService.begin(anyString(), anyString()))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Idempotency-Key reused with different payload"));

        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-conflict")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "%s" }
                                """.formatted(UUID.randomUUID(), VALID_REASON)))
                .andExpect(status().isConflict());
    }

    @Test
    void validationFailuresReturn422() throws Exception {
        UUID id1 = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        // Both scopes
        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-val-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "scProductId": "%s", "snapshotStepId": "%s", "reason": "%s" }
                                """.formatted(id1, prodId, stepId, VALID_REASON)))
                .andExpect(status().isUnprocessableEntity());

        // No scope
        mockMvc.perform(post("/api/v1/operations/reopen")
                        .header("Idempotency-Key", "k-val-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "reason": "%s" }
                                """.formatted(VALID_REASON)))
                .andExpect(status().isUnprocessableEntity());

        // Reason too short
        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-val-3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "short" }
                                """.formatted(id1)))
                .andExpect(status().isUnprocessableEntity());

        // 151 pieces
        List<String> tooMany = IntStream.range(0, 151).mapToObj(i -> "\"" + UUID.randomUUID() + "\"").toList();
        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-val-4")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": [%s], "reason": "%s" }
                                """.formatted(String.join(",", tooMany), VALID_REASON)))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void service409And422PropagateAsProblemDetail() throws Exception {
        UUID id1 = UUID.randomUUID();
        when(idempotencyService.begin(anyString(), anyString())).thenReturn(Optional.empty());
        when(repository.bypassWithContext(any(), any(), any()))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Operation is PASSED"));

        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-err-409")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "%s" }
                                """.formatted(id1, VALID_REASON)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Operation is PASSED"));

        when(repository.reopenWithContext(any(), any(), any()))
                .thenThrow(new BusinessRuleException("VENDOR operations cannot be reopened in v1"));

        mockMvc.perform(post("/api/v1/operations/reopen")
                        .header("Idempotency-Key", "k-err-422")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "%s" }
                                """.formatted(id1, VALID_REASON)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("VENDOR operations cannot be reopened in v1"));
    }

    private void assertAllEndpointsStatus(org.springframework.test.web.servlet.ResultMatcher expected) throws Exception {
        UUID id1 = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/operations/bypass")
                        .header("Idempotency-Key", "k-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "%s" }
                                """.formatted(id1, VALID_REASON)))
                .andExpect(expected);
        mockMvc.perform(post("/api/v1/operations/reopen")
                        .header("Idempotency-Key", "k-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "reason": "%s" }
                                """.formatted(id1, VALID_REASON)))
                .andExpect(expected);
        mockMvc.perform(post("/api/v1/operations/add")
                        .header("Idempotency-Key", "k-3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s"], "insertPosition": 1, "masterOperationId": "%s", "reason": "%s" }
                                """.formatted(id1, UUID.randomUUID(), VALID_REASON)))
                .andExpect(expected);
        mockMvc.perform(put("/api/v1/sc-products/{scProductId}/operation-sequence", prodId)
                        .header("Idempotency-Key", "k-4")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "orderedStepIds": ["%s", "%s"], "reason": "%s" }
                                """.formatted(id1, UUID.randomUUID(), VALID_REASON)))
                .andExpect(expected);
    }

    private static OperationControlRepository.OperationControlOutcome outcome(
            OperationControlType type, UUID scId, UUID id1) {
        return new OperationControlRepository.OperationControlOutcome(
                new OperationControlResult(type, List.of(id1), List.of(id1), List.of(id1), List.of()),
                List.of(new OperationControlRepository.ProductStepContext(scId, UUID.randomUUID(), id1)));
    }

    private static void assertPreAuthorize(String methodName, Class<?>... params) throws NoSuchMethodException {
        Method m = OperationControlController.class.getMethod(methodName, params);
        PreAuthorize ann = m.getAnnotation(PreAuthorize.class);
        assertNotNull(ann, methodName + " must have @PreAuthorize");
        assertEquals("@permissions.has('OPERATION_CONTROL')", ann.value());
    }
}
