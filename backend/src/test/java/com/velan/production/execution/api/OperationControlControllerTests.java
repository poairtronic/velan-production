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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OperationControlControllerTests {

    enum EndpointCase {
        BYPASS, REOPEN, ADD, RESEQUENCE
    }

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

    @Test
    void allEndpointsDeclareOperationControlPreAuthorize() throws NoSuchMethodException {
        assertPreAuthorize("bypass", String.class, BypassRequest.class, AuthenticatedUser.class);
        assertPreAuthorize("reopen", String.class, ReopenRequest.class, AuthenticatedUser.class);
        assertPreAuthorize("add", String.class, OperationControlDtos.AddOperationRequest.class, AuthenticatedUser.class);
        assertPreAuthorize("resequence", UUID.class, String.class,
                OperationControlDtos.ResequenceRequest.class, AuthenticatedUser.class);
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void pmReturns200ForEndpoint(EndpointCase endpoint) throws Exception {
        stubSuccess(endpoint);
        mockMvc.perform(buildValidRequest(endpoint, "k-pm-" + endpoint))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.controlType").value(endpoint.name()))
                .andExpect(jsonPath("$.affectedPieceCount").value(1));
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void nonPmRolesReturn403ForEndpoint(EndpointCase endpoint) throws Exception {
        for (String role : List.of("OPERATOR", "QC", "MANAGEMENT", "DESIGNER")) {
            setActor(UUID.randomUUID(), role.toLowerCase() + "@velan.test", role, Map.of(), Set.of("SC_STATUS_VIEW"));
            mockMvc.perform(buildValidRequest(endpoint, "k-403-" + role))
                    .andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void adminWithoutOverrideReturns403ForEndpoint(EndpointCase endpoint) throws Exception {
        setActor(UUID.randomUUID(), "admin@velan.test", "ADMIN", Map.of(), Set.of("USER_LIFECYCLE_MANAGE"));
        mockMvc.perform(buildValidRequest(endpoint, "k-adm-deny"))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void adminWithAllowOverrideReturns200ForEndpoint(EndpointCase endpoint) throws Exception {
        setActor(UUID.randomUUID(), "admin@velan.test", "ADMIN",
                Map.of("OPERATION_CONTROL", "ALLOW"), Set.of("USER_LIFECYCLE_MANAGE"));
        stubSuccess(endpoint);
        mockMvc.perform(buildValidRequest(endpoint, "k-adm-allow"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.controlType").value(endpoint.name()));
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void missingIdempotencyKeyReturns422ForEndpoint(EndpointCase endpoint) throws Exception {
        mockMvc.perform(buildValidRequest(endpoint, null))
                .andExpect(status().isUnprocessableEntity());
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void idempotentReplayInvokesServiceOnceAndReturnsSameResponse(EndpointCase endpoint) throws Exception {
        UUID id1 = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        OperationControlResult stored = new OperationControlResult(
                OperationControlType.valueOf(endpoint.name()), List.of(id1), List.of(id1), List.of(), List.of());
        String storedJson = jsonMapper.writeValueAsString(stored);

        when(idempotencyService.begin(anyString(), anyString()))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(storedJson));
        stubRepo(endpoint, scId, id1);

        MockHttpServletRequestBuilder req = buildValidRequest(endpoint, "k-rep-" + endpoint);
        mockMvc.perform(req).andExpect(status().isOk());
        mockMvc.perform(req).andExpect(status().isOk())
                .andExpect(jsonPath("$.controlType").value(endpoint.name()))
                .andExpect(jsonPath("$.affectedPieceCount").value(1));

        verifyRepoOnce(endpoint);
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void sameIdempotencyKeyDifferentBodyReturns409(EndpointCase endpoint) throws Exception {
        when(idempotencyService.begin(anyString(), anyString()))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Idempotency-Key reused with different payload"));

        mockMvc.perform(buildValidRequest(endpoint, "k-diff-" + endpoint))
                .andExpect(status().isConflict());
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void invalidScopeReturns422ForEndpoint(EndpointCase endpoint) throws Exception {
        String body = switch (endpoint) {
            case BYPASS, REOPEN -> """
                    { "pieceIds": ["%s"], "scProductId": "%s", "snapshotStepId": "%s", "reason": "%s" }
                    """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), VALID_REASON);
            case ADD -> """
                    { "pieceIds": ["%s"], "scProductId": "%s", "insertPosition": 1, "masterOperationId": "%s", "reason": "%s" }
                    """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), VALID_REASON);
            case RESEQUENCE -> """
                    { "orderedStepIds": [], "reason": "%s" }
                    """.formatted(VALID_REASON);
        };
        mockMvc.perform(buildRequest(endpoint, "k-scope", body))
                .andExpect(status().isUnprocessableEntity());

        if (endpoint != EndpointCase.RESEQUENCE) {
            String noScopeBody = switch (endpoint) {
                case BYPASS, REOPEN -> """
                        { "reason": "%s" }
                        """.formatted(VALID_REASON);
                case ADD -> """
                        { "insertPosition": 1, "masterOperationId": "%s", "reason": "%s" }
                        """.formatted(UUID.randomUUID(), VALID_REASON);
                case RESEQUENCE -> "";
            };
            mockMvc.perform(buildRequest(endpoint, "k-noscope", noScopeBody))
                    .andExpect(status().isUnprocessableEntity());
        }
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void reasonTooShortReturns422ForEndpoint(EndpointCase endpoint) throws Exception {
        mockMvc.perform(buildRequest(endpoint, "k-short", validBody(endpoint, "short")))
                .andExpect(status().isUnprocessableEntity());
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void bulk151ItemsReturns422ForEndpoint(EndpointCase endpoint) throws Exception {
        List<String> ids = IntStream.range(0, 151).mapToObj(i -> "\"" + UUID.randomUUID() + "\"").toList();
        String joined = String.join(",", ids);
        String body = switch (endpoint) {
            case BYPASS, REOPEN -> """
                    { "pieceIds": [%s], "reason": "%s" }
                    """.formatted(joined, VALID_REASON);
            case ADD -> """
                    { "pieceIds": [%s], "insertPosition": 1, "masterOperationId": "%s", "reason": "%s" }
                    """.formatted(joined, UUID.randomUUID(), VALID_REASON);
            case RESEQUENCE -> """
                    { "orderedStepIds": [%s], "reason": "%s" }
                    """.formatted(joined, VALID_REASON);
        };
        mockMvc.perform(buildRequest(endpoint, "k-151", body))
                .andExpect(status().isUnprocessableEntity());
    }

    @ParameterizedTest
    @EnumSource(EndpointCase.class)
    void service409And422PropagateAsErrorResponse(EndpointCase endpoint) throws Exception {
        when(idempotencyService.begin(anyString(), anyString())).thenReturn(Optional.empty());
        stubRepoThrow(endpoint, new ConflictException(ErrorCode.ERR_CONFLICT, "Conflict from service"));
        mockMvc.perform(buildValidRequest(endpoint, "k-409"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Conflict from service"));

        stubRepoThrow(endpoint, new BusinessRuleException("Rule violation from service"));
        mockMvc.perform(buildValidRequest(endpoint, "k-422"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("Rule violation from service"));
    }

    private void setActor(
            UUID userId, String email, String role, Map<String, String> overrides, Set<String> rolePerms) {
        currentActor = new AuthenticatedUser(userId, email, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(currentActor, null, List.of()));
        when(permissionRepository.findUserOverrides(userId)).thenReturn(overrides);
        when(permissionRepository.findRolePermissions(userId)).thenReturn(rolePerms);
    }

    private void stubSuccess(EndpointCase endpoint) {
        UUID id1 = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        when(idempotencyService.begin(anyString(), anyString())).thenReturn(Optional.empty());
        stubRepo(endpoint, scId, id1);
    }

    private void stubRepo(EndpointCase endpoint, UUID scId, UUID id1) {
        OperationControlRepository.OperationControlOutcome out = new OperationControlRepository.OperationControlOutcome(
                new OperationControlResult(OperationControlType.valueOf(endpoint.name()),
                        List.of(id1), List.of(id1), List.of(id1), List.of()),
                List.of(new OperationControlRepository.ProductStepContext(scId, UUID.randomUUID(), id1)));
        switch (endpoint) {
            case BYPASS -> when(repository.bypassWithContext(any(), any(), any())).thenReturn(out);
            case REOPEN -> when(repository.reopenWithContext(any(), any(), any())).thenReturn(out);
            case ADD -> when(repository.addOperationWithContext(any(), any(), any())).thenReturn(out);
            case RESEQUENCE -> when(repository.resequenceWithContext(any(), any(), any())).thenReturn(out);
        }
    }

    private void stubRepoThrow(EndpointCase endpoint, RuntimeException ex) {
        switch (endpoint) {
            case BYPASS -> org.mockito.Mockito.doThrow(ex).when(repository).bypassWithContext(any(), any(), any());
            case REOPEN -> org.mockito.Mockito.doThrow(ex).when(repository).reopenWithContext(any(), any(), any());
            case ADD -> org.mockito.Mockito.doThrow(ex).when(repository).addOperationWithContext(any(), any(), any());
            case RESEQUENCE -> org.mockito.Mockito.doThrow(ex).when(repository).resequenceWithContext(any(), any(), any());
        }
    }

    private void verifyRepoOnce(EndpointCase endpoint) {
        switch (endpoint) {
            case BYPASS -> verify(repository, times(1)).bypassWithContext(any(), any(), any());
            case REOPEN -> verify(repository, times(1)).reopenWithContext(any(), any(), any());
            case ADD -> verify(repository, times(1)).addOperationWithContext(any(), any(), any());
            case RESEQUENCE -> verify(repository, times(1)).resequenceWithContext(any(), any(), any());
        }
    }

    private MockHttpServletRequestBuilder buildValidRequest(EndpointCase endpoint, String idempotencyKey) {
        return buildRequest(endpoint, idempotencyKey, validBody(endpoint, VALID_REASON));
    }

    private MockHttpServletRequestBuilder buildRequest(
            EndpointCase endpoint, String idempotencyKey, String body) {
        HttpMethod method = endpoint == EndpointCase.RESEQUENCE ? HttpMethod.PUT : HttpMethod.POST;
        String path = switch (endpoint) {
            case BYPASS -> "/api/v1/operations/bypass";
            case REOPEN -> "/api/v1/operations/reopen";
            case ADD -> "/api/v1/operations/add";
            case RESEQUENCE -> "/api/v1/sc-products/" + UUID.randomUUID() + "/operation-sequence";
        };
        MockHttpServletRequestBuilder builder = request(method, path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        return builder;
    }

    private static String validBody(EndpointCase endpoint, String reason) {
        UUID id1 = UUID.randomUUID();
        return switch (endpoint) {
            case BYPASS, REOPEN -> """
                    { "pieceIds": ["%s"], "reason": "%s" }
                    """.formatted(id1, reason);
            case ADD -> """
                    { "pieceIds": ["%s"], "insertPosition": 1, "masterOperationId": "%s", "reason": "%s" }
                    """.formatted(id1, UUID.randomUUID(), reason);
            case RESEQUENCE -> """
                    { "orderedStepIds": ["%s", "%s"], "reason": "%s" }
                    """.formatted(id1, UUID.randomUUID(), reason);
        };
    }

    private static void assertPreAuthorize(String methodName, Class<?>... params) throws NoSuchMethodException {
        Method m = OperationControlController.class.getMethod(methodName, params);
        PreAuthorize ann = m.getAnnotation(PreAuthorize.class);
        assertNotNull(ann, methodName + " must have @PreAuthorize");
        assertEquals("@permissions.has('OPERATION_CONTROL')", ann.value());
    }
}
