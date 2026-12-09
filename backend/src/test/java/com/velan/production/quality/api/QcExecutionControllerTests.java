package com.velan.production.quality.api;

import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.QcWorklistSummaryResponse;
import com.velan.production.execution.api.WorklistController;
import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.quality.internal.application.QcClaimReleaseService;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class QcExecutionControllerTests {

    @Mock
    private QcExecutionService qcExecutionService;

    @Mock
    private QcClaimReleaseService qcClaimReleaseService;

    @Mock
    private WorklistService worklistService;

    @Mock
    private PermissionService permissionService;

    private MockMvc qcMockMvc;
    private MockMvc worklistMockMvc;

    @BeforeEach
    void setUp() {
        HandlerMethodArgumentResolver authUserResolver = new HandlerMethodArgumentResolver() {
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
                return null;
            }
        };

        qcMockMvc = MockMvcBuilders.standaloneSetup(new QcExecutionController(qcExecutionService, qcClaimReleaseService))
                .setCustomArgumentResolvers(authUserResolver)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        worklistMockMvc = MockMvcBuilders.standaloneSetup(new WorklistController(worklistService, permissionService))
                .setCustomArgumentResolvers(authUserResolver)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void release_endpoint_has_expected_preauthorize_expression() throws NoSuchMethodException {
        Method method = QcExecutionController.class.getMethod(
                "release", String.class, ReleaseQcPieceOperationsRequest.class, AuthenticatedUser.class);
        PreAuthorize ann = method.getAnnotation(PreAuthorize.class);
        assertNotNull(ann, "release must have @PreAuthorize");
        assertEquals(
                "@permissions.has('QC_MEASUREMENTS_WRITE') or @permissions.has('PLANNING_MANAGE')",
                ann.value());
    }

    @Test
    void release_missing_idempotency_key_returns_400() throws Exception {
        UUID scProductId = UUID.randomUUID();
        UUID snapshotStepId = UUID.randomUUID();
        UUID pieceOpId = UUID.randomUUID();
        when(qcClaimReleaseService.release(any(), isNull(), any()))
                .thenThrow(new ValidationException("Idempotency-Key header is required"));

        qcMockMvc.perform(post("/api/v1/qc/piece-operations/release")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scProductId": "%s",
                                  "snapshotStepId": "%s",
                                  "pieceOperationIds": ["%s"],
                                  "reason": "Inspector went on leave"
                                }
                                """.formatted(scProductId, snapshotStepId, pieceOpId)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void release_short_reason_returns_400() throws Exception {
        UUID scProductId = UUID.randomUUID();
        UUID snapshotStepId = UUID.randomUUID();
        UUID pieceOpId = UUID.randomUUID();
        when(qcClaimReleaseService.release(any(), eq("rel-key-1"), any()))
                .thenThrow(new ValidationException("Release reason is required and must be over 10 characters"));

        qcMockMvc.perform(post("/api/v1/qc/piece-operations/release")
                        .header("Idempotency-Key", "rel-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scProductId": "%s",
                                  "snapshotStepId": "%s",
                                  "pieceOperationIds": ["%s"],
                                  "reason": "short"
                                }
                                """.formatted(scProductId, snapshotStepId, pieceOpId)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void release_self_or_supervisor_returns_200_and_unauthorized_returns_403() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID snapshotStepId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();
        UUID pieceOpId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        ReleaseQcPieceOperationsResponse response = new ReleaseQcPieceOperationsResponse(
                scId, scProductId, snapshotStepId, operationId, sectionId, 1,
                List.of(new ReleaseQcPieceOperationsResponse.ReleasedQcPieceOperationItem(
                        pieceOpId, pieceId, "SN-001", "QC_PENDING", userId, 2L)));

        when(qcClaimReleaseService.release(any(), eq("rel-key-ok"), any())).thenReturn(response);
        when(qcClaimReleaseService.release(any(), eq("rel-key-403"), any()))
                .thenThrow(new AccessDeniedException("Not allowed"));

        String body = """
                {
                  "scProductId": "%s",
                  "snapshotStepId": "%s",
                  "pieceOperationIds": ["%s"],
                  "reason": "Shift handover release"
                }
                """.formatted(scProductId, snapshotStepId, pieceOpId);

        qcMockMvc.perform(post("/api/v1/qc/piece-operations/release")
                        .header("Idempotency-Key", "rel-key-ok")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releasedCount").value(1))
                .andExpect(jsonPath("$.items[0].status").value("QC_PENDING"));

        qcMockMvc.perform(post("/api/v1/qc/piece-operations/release")
                        .header("Idempotency-Key", "rel-key-403")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
    }

    @Test
    void vendor_open_grid_submit_pass_through_to_service() throws Exception {
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID snapshotStepId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();
        UUID pieceOpId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();

        when(qcExecutionService.open(any(), eq("open-vendor-1"), any()))
                .thenReturn(new OpenQcPieceOperationsResponse(
                        scId, scProductId, snapshotStepId, operationId, sectionId, 1, 0,
                        List.of(new OpenQcPieceOperationsResponse.OpenedQcPieceOperationItem(
                                pieceOpId, pieceId, "SN-V1", "QC_IN_PROGRESS", Instant.now(), UUID.randomUUID(), 1L))));
        when(qcExecutionService.getGrid(eq(scProductId), eq(snapshotStepId), any()))
                .thenReturn(new QcGridResponse(
                        scId, scProductId, snapshotStepId, operationId, sectionId, "Vendor Plating",
                        List.of(), List.of()));
        when(qcExecutionService.submit(any(), eq("submit-vendor-1"), any()))
                .thenReturn(new SubmitQcPieceOperationsResponse(
                        scProductId, snapshotStepId, 1, 0,
                        List.of(new SubmitQcPieceOperationsResponse.SubmittedPieceItem(
                                pieceOpId, pieceId, "SN-V1", "PASSED", "IN_PRODUCTION", UUID.randomUUID(), 2L, Instant.now(), UUID.randomUUID())),
                        List.of()));

        qcMockMvc.perform(post("/api/v1/qc/piece-operations/open")
                        .header("Idempotency-Key", "open-vendor-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scProductId": "%s",
                                  "snapshotStepId": "%s",
                                  "pieceOperationIds": ["%s"]
                                }
                                """.formatted(scProductId, snapshotStepId, pieceOpId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("QC_IN_PROGRESS"));

        qcMockMvc.perform(get("/api/v1/qc/piece-operations/grid")
                        .param("scProductId", scProductId.toString())
                        .param("snapshotStepId", snapshotStepId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scProductId").value(scProductId.toString()));

        qcMockMvc.perform(post("/api/v1/qc/piece-operations/submit")
                        .header("Idempotency-Key", "submit-vendor-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scProductId": "%s",
                                  "snapshotStepId": "%s",
                                  "pieceOperations": [
                                    { "pieceOperationId": "%s", "version": 1 }
                                  ]
                                }
                                """.formatted(scProductId, snapshotStepId, pieceOpId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.submittedCount").value(1));

        verify(qcExecutionService).open(any(), eq("open-vendor-1"), any());
        verify(qcExecutionService).getGrid(eq(scProductId), eq(snapshotStepId), any());
        verify(qcExecutionService).submit(any(), eq("submit-vendor-1"), any());
    }

    @Test
    void worklist_and_summary_json_expose_enriched_vendor_and_claim_fields() throws Exception {
        UUID trackerId = UUID.randomUUID();
        UUID startedBy = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T05:00:00Z");

        QcWorklistResponse.QcWorklistItem item = new QcWorklistResponse.QcWorklistItem(
                UUID.randomUUID(), UUID.randomUUID(), "SN-01", 1, "IN_PRODUCTION", "QC_PENDING",
                UUID.randomUUID(), "SC-100", now, UUID.randomUUID(), "Valve",
                UUID.randomUUID(), 3, UUID.randomUUID(), "OP30", "Vendor Coat",
                UUID.randomUUID(), "SEC-A", 1L, now, startedBy, now,
                "VENDOR", trackerId, "DC-2026-01", "Acme Plating", "RM", "Inactive QC", true);

        when(worklistService.qcWorklist(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new QcWorklistResponse(LocalDate.of(2026, 12, 9), 0, 50, 1, 1, List.of(item)));

        QcWorklistSummaryResponse.QcSummaryItem summaryItem = new QcWorklistSummaryResponse.QcSummaryItem(
                UUID.randomUUID(), "SC-100", UUID.randomUUID(), "Valve",
                UUID.randomUUID(), 3, UUID.randomUUID(), "OP30", "Vendor Coat",
                UUID.randomUUID(), "SEC-A", 2L, 1L, 0L, "VENDOR", 1L);

        when(worklistService.qcSummary(any(), any()))
                .thenReturn(new QcWorklistSummaryResponse(LocalDate.of(2026, 12, 9), List.of(summaryItem)));

        worklistMockMvc.perform(get("/api/v1/worklists/qc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].operationKind").value("VENDOR"))
                .andExpect(jsonPath("$.items[0].qcRoute").value("RM"))
                .andExpect(jsonPath("$.items[0].vendorDcTrackerId").value(trackerId.toString()))
                .andExpect(jsonPath("$.items[0].dcNumber").value("DC-2026-01"))
                .andExpect(jsonPath("$.items[0].vendorName").value("Acme Plating"))
                .andExpect(jsonPath("$.items[0].qcStartedByName").value("Inactive QC"))
                .andExpect(jsonPath("$.items[0].qcStartedByInactive").value(true));

        worklistMockMvc.perform(get("/api/v1/worklists/qc/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].operationKind").value("VENDOR"))
                .andExpect(jsonPath("$.items[0].inactiveClaimCount").value(1));
    }
}
