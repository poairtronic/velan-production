package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.AwaitingAssignmentReasonCode;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.application.ExceptionExecutionDispatcherService;
import com.velan.production.quality.internal.application.ExtraProcessExecutionService;
import com.velan.production.quality.internal.application.ReturnExecutionService;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ExceptionExecutionControllerTests {

    @Mock
    private ExceptionExecutionDispatcherService dispatcher;

    private MockMvc mockMvc;
    private HandlerMethodArgumentResolver authUserResolver;

    @BeforeEach
    void setUp() {
        authUserResolver = new HandlerMethodArgumentResolver() {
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
                return new AuthenticatedUser(UUID.randomUUID(), "pm1", List.of("PM"), false);
            }
        };

        mockMvc = MockMvcBuilders.standaloneSetup(new ExceptionExecutionController(dispatcher))
                .setCustomArgumentResolvers(authUserResolver)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void endpointsHaveExpectedPreAuthorizePermissions() throws NoSuchMethodException {
        Method single = ExceptionExecutionController.class.getMethod(
                "executeSingle", UUID.class, String.class, ExecuteExceptionRequest.class, AuthenticatedUser.class);
        assertEquals("@permissions.has('QC_DISPOSITION_DECIDE')", single.getAnnotation(PreAuthorize.class).value());

        Method bulk = ExceptionExecutionController.class.getMethod(
                "executeBulk", String.class, BulkExecuteExceptionsRequest.class, AuthenticatedUser.class);
        assertEquals("@permissions.has('QC_DISPOSITION_DECIDE')", bulk.getAnnotation(PreAuthorize.class).value());

        Method awaiting = ExceptionExecutionController.class.getMethod(
                "awaitingAssignment", UUID.class, UUID.class, AwaitingAssignmentReasonCode.class, int.class, int.class);
        assertEquals(
                "@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE')",
                awaiting.getAnnotation(PreAuthorize.class).value());

        Method awaitingRepl = ExceptionExecutionController.class.getMethod(
                "awaitingReplacementRelease", UUID.class, UUID.class, int.class, int.class);
        assertEquals(
                "@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE')",
                awaitingRepl.getAnnotation(PreAuthorize.class).value());
    }

    @Test
    void singleAndBulkExecuteForExtraProcessAndReturnAndRejectReturns422() throws Exception {
        UUID exId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T12:00:00Z");

        ExceptionExecutionResult extraRes = new ExceptionExecutionResult(
                exId, pieceId, ExecutionType.EXTRA_PROCESS, QcExceptionStatus.EXECUTED,
                null, UUID.randomUUID(), UUID.randomUUID(), null, actorId, now, 2L);
        when(dispatcher.execute(any(), eq("k-extra"), any())).thenReturn(extraRes);

        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-extra")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "EXTRA_PROCESS", "extraOperationId": "%s", "expectedVersion": 1 }
                                """.formatted(opId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executionType").value("EXTRA_PROCESS"))
                .andExpect(jsonPath("$.status").value("EXECUTED"));

        ExceptionExecutionResult returnRes = new ExceptionExecutionResult(
                exId, pieceId, ExecutionType.RETURN, QcExceptionStatus.EXECUTED,
                stepId, null, null, null, actorId, now, 2L);
        when(dispatcher.executeBulk(anyList(), eq("k-ret-bulk"), any())).thenReturn(List.of(returnRes));

        mockMvc.perform(post("/api/v1/qc/exceptions/execute")
                        .header("Idempotency-Key", "k-ret-bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "exceptions": [{ "exceptionId": "%s", "expectedVersion": 1 }],
                                  "executionType": "RETURN",
                                  "targetSnapshotStepId": "%s"
                                }
                                """.formatted(exId, stepId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executedCount").value(1))
                .andExpect(jsonPath("$.executionType").value("RETURN"));

        // Dispatcher rejects forbidden extra fields for REJECT_AND_RESTART with 422
        ExtraProcessExecutionService extraSvc = Mockito.mock(ExtraProcessExecutionService.class);
        ReturnExecutionService returnSvc = Mockito.mock(ReturnExecutionService.class);
        ExceptionExecutionRepository execRepo = Mockito.mock(ExceptionExecutionRepository.class);
        PermissionService perm = Mockito.mock(PermissionService.class);
        ExceptionExecutionDispatcherService realDispatcher =
                new ExceptionExecutionDispatcherService(extraSvc, returnSvc, execRepo, perm);

        MockMvc realMvc = MockMvcBuilders.standaloneSetup(new ExceptionExecutionController(realDispatcher))
                .setCustomArgumentResolvers(authUserResolver)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        realMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-rej")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "REJECT_AND_RESTART", "instructions": "bad", "expectedVersion": 1 }
                                """))
                .andExpect(status().is(422));

        realMvc.perform(post("/api/v1/qc/exceptions/execute")
                        .header("Idempotency-Key", "k-rej-bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "exceptions": [{ "exceptionId": "%s", "expectedVersion": 1 }],
                                  "executionType": "REJECT_AND_RESTART",
                                  "targetSnapshotStepId": "%s"
                                }
                                """.formatted(exId, stepId)))
                .andExpect(status().is(422));
    }

    @Test
    void errorMappingsFor151DuplicatesMissingIdempotencyConflictAndForbidden() throws Exception {
        UUID exId = UUID.randomUUID();

        // 151 rejected by bean validation (@Size max=150) -> 400
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < 151; i++) {
            if (i > 0) items.append(",");
            items.append("{\"exceptionId\":\"").append(UUID.randomUUID()).append("\"}");
        }
        mockMvc.perform(post("/api/v1/qc/exceptions/execute")
                        .header("Idempotency-Key", "k-151")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "exceptions": [%s], "executionType": "RETURN", "targetSnapshotStepId": "%s" }
                                """.formatted(items, UUID.randomUUID())))
                .andExpect(status().isBadRequest());

        doThrow(new ValidationException("Idempotency-Key header is required"))
                .when(dispatcher).execute(any(), eq(null), any());
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "RETURN", "targetSnapshotStepId": "%s" }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest());

        doThrow(new ConflictException("Disposition mismatch"))
                .when(dispatcher).execute(any(), eq("k-409"), any());
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-409")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "RETURN", "targetSnapshotStepId": "%s" }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isConflict());

        doThrow(new AccessDeniedException("Forbidden"))
                .when(dispatcher).execute(any(), eq("k-403"), any());
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-403")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "RETURN", "targetSnapshotStepId": "%s" }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isForbidden());
    }

    @Test
    void awaitingAssignmentSupportsRbacBothReasonCodesFiltersAndPaging() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T12:00:00Z");

        AwaitingAssignmentItemResponse extraItem = new AwaitingAssignmentItemResponse(
                UUID.randomUUID(), scId, "SC-1", scProdId, "Flange", UUID.randomUUID(), "SC-1/Flange/001",
                UUID.randomUUID(), UUID.randomUUID(), "Grinding", ExecutionType.EXTRA_PROCESS,
                AwaitingAssignmentReasonCode.EXTRA_PROCESS_AWAITING_ASSIGNMENT, now, UUID.randomUUID());
        AwaitingAssignmentItemResponse returnItem = new AwaitingAssignmentItemResponse(
                UUID.randomUUID(), scId, "SC-1", scProdId, "Flange", UUID.randomUUID(), "SC-1/Flange/002",
                UUID.randomUUID(), UUID.randomUUID(), "Turning", ExecutionType.RETURN,
                AwaitingAssignmentReasonCode.RETURN_AWAITING_ASSIGNMENT, now, UUID.randomUUID());

        when(dispatcher.listAwaitingAssignment(scId, scProdId, null, 0, 50))
                .thenReturn(new PageQuery.PageResult<>(List.of(extraItem, returnItem), 0, 50, 2L, 1));

        mockMvc.perform(get("/api/v1/qc/exceptions/awaiting-assignment")
                        .param("scId", scId.toString())
                        .param("scProductId", scProdId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].reasonCode").value("EXTRA_PROCESS_AWAITING_ASSIGNMENT"))
                .andExpect(jsonPath("$.items[1].reasonCode").value("RETURN_AWAITING_ASSIGNMENT"));

        // Once assigned, list returns empty
        when(dispatcher.listAwaitingAssignment(scId, scProdId, AwaitingAssignmentReasonCode.RETURN_AWAITING_ASSIGNMENT, 0, 50))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 50, 0L, 0));
        mockMvc.perform(get("/api/v1/qc/exceptions/awaiting-assignment")
                        .param("scId", scId.toString())
                        .param("scProductId", scProdId.toString())
                        .param("reasonCode", "RETURN_AWAITING_ASSIGNMENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // Forbidden without PLANNING_VIEW or PLANNING_MANAGE
        PermissionService noPerm = Mockito.mock(PermissionService.class);
        when(noPerm.has("PLANNING_VIEW")).thenReturn(false);
        when(noPerm.has("PLANNING_MANAGE")).thenReturn(false);
        ExceptionExecutionDispatcherService rbacDispatcher = new ExceptionExecutionDispatcherService(
                Mockito.mock(ExtraProcessExecutionService.class),
                Mockito.mock(ReturnExecutionService.class),
                Mockito.mock(ExceptionExecutionRepository.class),
                noPerm);
        MockMvc rbacMvc = MockMvcBuilders.standaloneSetup(new ExceptionExecutionController(rbacDispatcher))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        rbacMvc.perform(get("/api/v1/qc/exceptions/awaiting-assignment"))
                .andExpect(status().isForbidden());

        // Allowed with PLANNING_MANAGE (e.g. PM)
        PermissionService pmPerm = Mockito.mock(PermissionService.class);
        when(pmPerm.has("PLANNING_VIEW")).thenReturn(false);
        when(pmPerm.has("PLANNING_MANAGE")).thenReturn(true);
        ExceptionExecutionRepository emptyRepo = Mockito.mock(ExceptionExecutionRepository.class);
        when(emptyRepo.findAwaitingAssignment(null, null, null, 0, 50))
                .thenReturn(new PageQuery.PageResult<>(List.of(), 0, 50, 0L, 0));
        ExceptionExecutionDispatcherService pmDispatcher = new ExceptionExecutionDispatcherService(
                Mockito.mock(ExtraProcessExecutionService.class),
                Mockito.mock(ReturnExecutionService.class),
                emptyRepo,
                pmPerm);
        MockMvc pmMvc = MockMvcBuilders.standaloneSetup(new ExceptionExecutionController(pmDispatcher))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        pmMvc.perform(get("/api/v1/qc/exceptions/awaiting-assignment"))
                .andExpect(status().isOk());

        // Size > 200 rejected
        PermissionService hasPerm = Mockito.mock(PermissionService.class);
        when(hasPerm.has("PLANNING_VIEW")).thenReturn(true);
        ExceptionExecutionDispatcherService pageDispatcher = new ExceptionExecutionDispatcherService(
                Mockito.mock(ExtraProcessExecutionService.class),
                Mockito.mock(ReturnExecutionService.class),
                Mockito.mock(ExceptionExecutionRepository.class),
                hasPerm);
        MockMvc pageMvc = MockMvcBuilders.standaloneSetup(new ExceptionExecutionController(pageDispatcher))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        pageMvc.perform(get("/api/v1/qc/exceptions/awaiting-assignment").param("size", "201"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @SuppressWarnings("unchecked")
    void awaitingAssignmentUsesAtMost2SqlStatements() {
        JdbcTemplate jdbc = Mockito.mock(JdbcTemplate.class);
        AtomicInteger sqlCount = new AtomicInteger();

        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenAnswer(inv -> {
            sqlCount.incrementAndGet();
            return 1L;
        });
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(inv -> {
            sqlCount.incrementAndGet();
            return new ArrayList<AwaitingAssignmentItemResponse>();
        });

        ObjectProvider<JdbcTemplate> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);
        JdbcExceptionExecutionRepository repo = new JdbcExceptionExecutionRepository(provider);

        repo.findAwaitingAssignment(UUID.randomUUID(), null, null, 0, 50);
        assertEquals(2, sqlCount.get());
        assertTrue(sqlCount.get() <= 2);
    }

    @Test
    void continueSingleReturns200() throws Exception {
        UUID exId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-10T11:45:00Z");

        ExceptionExecutionResult contRes = new ExceptionExecutionResult(
                exId, pieceId, ExecutionType.CONTINUE, QcExceptionStatus.RESOLVED,
                null, null, null, null, actorId, now, 2L);
        when(dispatcher.execute(any(), eq("k-cont-1"), any())).thenReturn(contRes);

        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-cont-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "CONTINUE", "expectedVersion": 1 }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exceptionId").value(exId.toString()))
                .andExpect(jsonPath("$.executionType").value("CONTINUE"))
                .andExpect(jsonPath("$.status").value("RESOLVED"));
    }

    @Test
    void continueBulkReturns200() throws Exception {
        UUID exId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-10T11:45:00Z");

        ExceptionExecutionResult contRes = new ExceptionExecutionResult(
                exId, pieceId, ExecutionType.CONTINUE, QcExceptionStatus.RESOLVED,
                null, null, null, null, actorId, now, 2L);
        when(dispatcher.executeBulk(anyList(), eq("k-cont-bulk"), any())).thenReturn(List.of(contRes));

        mockMvc.perform(post("/api/v1/qc/exceptions/execute")
                        .header("Idempotency-Key", "k-cont-bulk")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "exceptions": [{ "exceptionId": "%s", "expectedVersion": 1 }],
                                  "executionType": "CONTINUE"
                                }
                                """.formatted(exId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executedCount").value(1))
                .andExpect(jsonPath("$.executionType").value("CONTINUE"))
                .andExpect(jsonPath("$.results[0].status").value("RESOLVED"));
    }

    @Test
    void continueWithExtraFieldsReturns422() throws Exception {
        UUID exId = UUID.randomUUID();
        ExtraProcessExecutionService extraSvc = Mockito.mock(ExtraProcessExecutionService.class);
        ReturnExecutionService returnSvc = Mockito.mock(ReturnExecutionService.class);
        ExceptionExecutionRepository execRepo = Mockito.mock(ExceptionExecutionRepository.class);
        PermissionService perm = Mockito.mock(PermissionService.class);
        ExceptionExecutionDispatcherService realDispatcher =
                new ExceptionExecutionDispatcherService(extraSvc, returnSvc, execRepo, perm);

        MockMvc realMvc = MockMvcBuilders.standaloneSetup(new ExceptionExecutionController(realDispatcher))
                .setCustomArgumentResolvers(authUserResolver)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        realMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-cont-bad")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "CONTINUE", "instructions": "bad", "expectedVersion": 1 }
                                """))
                .andExpect(status().is(422));

        realMvc.perform(post("/api/v1/qc/exceptions/execute")
                        .header("Idempotency-Key", "k-cont-bulk-bad")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "exceptions": [{ "exceptionId": "%s", "expectedVersion": 1 }],
                                  "executionType": "CONTINUE",
                                  "targetSnapshotStepId": "%s"
                                }
                                """.formatted(exId, UUID.randomUUID())))
                .andExpect(status().is(422));
    }

    @Test
    void continueByNonPmReturns403() throws Exception {
        UUID exId = UUID.randomUUID();
        doThrow(new AccessDeniedException("Missing permission: QC_DISPOSITION_DECIDE"))
                .when(dispatcher).execute(any(), eq("k-cont-403"), any());

        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/execute", exId)
                        .header("Idempotency-Key", "k-cont-403")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "executionType": "CONTINUE", "expectedVersion": 1 }
                                """))
                .andExpect(status().isForbidden());
    }
}
