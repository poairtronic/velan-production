package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.application.ExceptionExecutionDispatcherService;
import com.velan.production.quality.internal.application.ExtraProcessExecutionService;
import com.velan.production.quality.internal.application.RejectAndRestartExecutionService;
import com.velan.production.quality.internal.application.ReturnExecutionService;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RejectAndRestartApiTests {

    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-09T13:00:00Z");

    private ExceptionExecutionRepository execRepo;
    private PermissionService perm;
    private IdempotencyService idem;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        execRepo = Mockito.mock(ExceptionExecutionRepository.class);
        perm = Mockito.mock(PermissionService.class);
        when(perm.has("QC_DISPOSITION_DECIDE")).thenReturn(true);
        idem = Mockito.mock(IdempotencyService.class);
        when(idem.begin(anyString(), anyString())).thenReturn(Optional.empty());

        RejectAndRestartExecutionService rejectSvc = new RejectAndRestartExecutionService(
                execRepo, perm, idem, Mockito.mock(AuditService.class), null, null, JsonMapper.builder().build(), Clock.fixed(NOW, ZoneOffset.UTC));
        ExceptionExecutionDispatcherService dispatcher = new ExceptionExecutionDispatcherService(
                Mockito.mock(ExtraProcessExecutionService.class),
                Mockito.mock(ReturnExecutionService.class),
                rejectSvc,
                execRepo,
                perm);

        HandlerMethodArgumentResolver authResolver = new HandlerMethodArgumentResolver() {
            @Override public boolean supportsParameter(MethodParameter p) { return AuthenticatedUser.class.isAssignableFrom(p.getParameterType()); }
            @Override public Object resolveArgument(MethodParameter p, ModelAndViewContainer m, NativeWebRequest w, WebDataBinderFactory b) {
                return new AuthenticatedUser(ACTOR_ID, "pm1", List.of("PM"), false);
            }
        };

        mockMvc = MockMvcBuilders.standaloneSetup(new ExceptionExecutionController(dispatcher))
                .setCustomArgumentResolvers(authResolver)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void rejectSingleAndBulkSuccessAndReplay() throws Exception {
        UUID exId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID replId = UUID.randomUUID();

        ExceptionExecutionResult res = new ExceptionExecutionResult(
                exId, pieceId, ExecutionType.REJECT_AND_RESTART, QcExceptionStatus.EXECUTED,
                null, null, null, replId, ACTOR_ID, NOW, 2L);
        when(execRepo.executeRejectAndRestartBulkWithContext(anyList(), any(), any()))
                .thenReturn(List.of(new ExceptionExecutionRepository.RejectAndRestartOutcome(
                        res, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())));

        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-rej-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "REJECT_AND_RESTART", "expectedVersion": 1 }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executionType").value("REJECT_AND_RESTART"))
                .andExpect(jsonPath("$.replacementPieceId").value(replId.toString()));

        mockMvc.perform(post("/api/v1/qc/exceptions/execute")
                        .header("Idempotency-Key", "k-rej-bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "exceptions": [{ "exceptionId": "%s", "expectedVersion": 1 }],
                                  "executionType": "REJECT_AND_RESTART"
                                }
                                """.formatted(exId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executedCount").value(1))
                .andExpect(jsonPath("$.results[0].replacementPieceId").value(replId.toString()));

        // Replayed Idempotency-Key
        String json = JsonMapper.builder().build().writeValueAsString(List.of(res));
        when(idem.begin(anyString(), anyString())).thenReturn(Optional.of(json));
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-rej-replay")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "REJECT_AND_RESTART", "expectedVersion": 1 }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replacementPieceId").value(replId.toString()));
        verify(execRepo, Mockito.times(2)).executeRejectAndRestartBulkWithContext(anyList(), any(), any());
    }

    @Test
    void rejectValidationForbiddenExtraFields151DuplicatesDispositionMismatchAndRbac() throws Exception {
        UUID exId = UUID.randomUUID();

        // Forbidden extra fields -> 422 naming the field
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-f1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "REJECT_AND_RESTART", "targetSnapshotStepId": "%s" }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message", containsString("targetSnapshotStepId")));

        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-f2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "REJECT_AND_RESTART", "extraOperationId": "%s" }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message", containsString("extraOperationId")));

        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-f3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "REJECT_AND_RESTART", "instructions": "not allowed" }
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message", containsString("instructions")));

        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-f4")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "REJECT_AND_RESTART", "dynamicLimits": [{"parameterId": "%s"}] }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message", containsString("dynamicLimits")));

        // 151 rejected -> 400
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < 151; i++) {
            if (i > 0) items.append(",");
            items.append("{\"exceptionId\":\"").append(UUID.randomUUID()).append("\"}");
        }
        mockMvc.perform(post("/api/v1/qc/exceptions/execute")
                        .header("Idempotency-Key", "k-151")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "exceptions": [%s], "executionType": "REJECT_AND_RESTART" }
                                """.formatted(items)))
                .andExpect(status().isBadRequest());

        // Duplicate ids -> 400
        mockMvc.perform(post("/api/v1/qc/exceptions/execute")
                        .header("Idempotency-Key", "k-dup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "exceptions": [{"exceptionId": "%s"}, {"exceptionId": "%s"}],
                                  "executionType": "REJECT_AND_RESTART"
                                }
                                """.formatted(exId, exId)))
                .andExpect(status().isBadRequest());

        // Type mismatch -> 409
        when(execRepo.executeRejectAndRestartBulkWithContext(anyList(), any(), any()))
                .thenThrow(new ConflictException("disposition must be REJECT_AND_RESTART"));
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-409")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "REJECT_AND_RESTART", "expectedVersion": 1 }
                                """))
                .andExpect(status().isConflict());

        // RBAC forbidden -> 403
        when(perm.has("QC_DISPOSITION_DECIDE")).thenReturn(false);
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-403")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "REJECT_AND_RESTART", "expectedVersion": 1 }
                                """))
                .andExpect(status().isForbidden());
        verify(execRepo, never()).executeExtraProcessBulk(any(), any(), any());
    }
}
