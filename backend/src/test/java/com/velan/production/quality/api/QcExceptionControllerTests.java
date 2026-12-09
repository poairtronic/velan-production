package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.application.QcExceptionService;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import java.lang.reflect.Method;
import java.time.Instant;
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
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class QcExceptionControllerTests {

    @Mock
    private QcExceptionService service;

    private MockMvc mockMvc;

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

        mockMvc = MockMvcBuilders.standaloneSetup(new QcExceptionController(service))
                .setCustomArgumentResolvers(authUserResolver)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void endpoints_have_expected_preauthorize_expressions() throws NoSuchMethodException {
        Method listMethod = QcExceptionController.class.getMethod(
                "list", UUID.class, UUID.class, UUID.class, QcExceptionStatus.class, int.class, int.class);
        assertEquals(
                "@permissions.has('QC_DISPOSITION_DECIDE') or @permissions.has('PLANNING_VIEW')",
                listMethod.getAnnotation(PreAuthorize.class).value());

        Method detailMethod = QcExceptionController.class.getMethod("detail", UUID.class);
        assertEquals(
                "@permissions.has('QC_DISPOSITION_DECIDE') or @permissions.has('PLANNING_VIEW')",
                detailMethod.getAnnotation(PreAuthorize.class).value());

        Method decideMethod = QcExceptionController.class.getMethod(
                "decide", UUID.class, String.class, QcExceptionController.DispositionRequest.class, AuthenticatedUser.class);
        PreAuthorize decideAnn = decideMethod.getAnnotation(PreAuthorize.class);
        assertNotNull(decideAnn);
        assertEquals("@permissions.has('QC_DISPOSITION_DECIDE')", decideAnn.value());
    }

    @Test
    void list_filters_and_paging_and_detail() throws Exception {
        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T06:00:00Z");

        when(service.listQuarantined(eq(scId), isNull(), isNull(), eq(QcExceptionStatus.OPEN), eq(1), eq(25)))
                .thenReturn(List.of(new QcExceptionRepository.QuarantinedPieceItem(
                        excId, scId, "SC-100", UUID.randomUUID(), UUID.randomUUID(), pieceId, "SN-01",
                        opId, 1, QcExceptionStatus.OPEN, null, "QC fail", UUID.randomUUID(), now, 1L)));

        mockMvc.perform(get("/api/v1/qc/exceptions")
                        .param("scId", scId.toString())
                        .param("status", "OPEN")
                        .param("page", "1")
                        .param("size", "25"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].exceptionId").value(excId.toString()))
                .andExpect(jsonPath("$[0].serialNumber").value("SN-01"));

        when(service.getDetail(excId)).thenReturn(new QcExceptionRecord(
                excId, scId, pieceId, opId, 1, "QC_FAIL", "QC fail", QcExceptionStatus.DECIDED,
                "PENDING", null, UUID.randomUUID(), now, 2L, PmDispositionType.CONTINUE, UUID.randomUUID(), now));

        mockMvc.perform(get("/api/v1/qc/exceptions/{id}", excId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECIDED"))
                .andExpect(jsonPath("$.currentDisposition").value("CONTINUE"));
    }

    @Test
    void decide_error_mapping_and_success() throws Exception {
        UUID excId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T06:00:00Z");

        doThrow(new ValidationException("Idempotency-Key header is required"))
                .when(service).decide(any(), isNull(), any());
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/disposition", excId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "disposition": "CONTINUE", "reason": "Concession approved by PM" }
                                """))
                .andExpect(status().isBadRequest());

        doThrow(new ValidationException("Reason too short"))
                .when(service).decide(any(), eq("k-short"), any());
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/disposition", excId)
                        .header("Idempotency-Key", "k-short")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "disposition": "CONTINUE", "reason": "short" }
                                """))
                .andExpect(status().isBadRequest());

        doThrow(new AccessDeniedException("Forbidden"))
                .when(service).decide(any(), eq("k-403"), any());
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/disposition", excId)
                        .header("Idempotency-Key", "k-403")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "disposition": "CONTINUE", "reason": "Concession approved by PM" }
                                """))
                .andExpect(status().isForbidden());

        doThrow(new NotFoundException("QC exception not found"))
                .when(service).decide(any(), eq("k-404"), any());
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/disposition", excId)
                        .header("Idempotency-Key", "k-404")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "disposition": "CONTINUE", "reason": "Concession approved by PM" }
                                """))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/disposition", excId)
                        .header("Idempotency-Key", "k-bad-disp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "disposition": "INVALID_OPT", "reason": "Concession approved by PM" }
                                """))
                .andExpect(status().isBadRequest());

        doThrow(new ConflictException("Version mismatch or EXECUTED"))
                .when(service).decide(any(), eq("k-409"), any());
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/disposition", excId)
                        .header("Idempotency-Key", "k-409")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "disposition": "CONTINUE", "reason": "Concession approved by PM", "expectedVersion": 1 }
                                """))
                .andExpect(status().isConflict());

        doReturn(new DecideQcExceptionResponse(
                excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                QcExceptionStatus.DECIDED, PmDispositionType.CONTINUE, "Concession approved by PM",
                UUID.randomUUID(), now, 2L, 1))
                .when(service).decide(any(), eq("k-ok"), any());
        mockMvc.perform(post("/api/v1/qc/exceptions/{id}/disposition", excId)
                        .header("Idempotency-Key", "k-ok")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "disposition": "CONTINUE", "reason": "Concession approved by PM", "expectedVersion": 1 }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECIDED"))
                .andExpect(jsonPath("$.disposition").value("CONTINUE"));
    }
}
