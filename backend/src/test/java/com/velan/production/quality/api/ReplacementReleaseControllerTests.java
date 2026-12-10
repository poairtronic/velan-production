package com.velan.production.quality.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.velan.production.quality.internal.application.ReplacementReleaseService;
import com.velan.production.quality.internal.domain.ReplacementReleasePort;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

class ReplacementReleaseControllerTests {

    private static final Instant NOW = Instant.parse("2026-12-10T11:45:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID PM_ID = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");

    private ReplacementReleaseService releaseService;
    private MockMvc mockMvc;
    private AuthenticatedUser currentActor;

    @BeforeEach
    void setUp() {
        releaseService = mock(ReplacementReleaseService.class);
        currentActor = new AuthenticatedUser(PM_ID, "pm@velan.test", List.of("PM"), false);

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

        mockMvc = MockMvcBuilders.standaloneSetup(new ReplacementReleaseController(releaseService))
                .setCustomArgumentResolvers(authResolver)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void releaseSingleReturns200WithSerialAndReadiedOperation() throws Exception {
        UUID pieceId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        ReleaseReplacementResult result = new ReleaseReplacementResult(
                pieceId, scId, "SC-1/Flange/001-R1", opId, "Cutting", PM_ID, NOW, 2L);
        when(releaseService.releaseBulk(any(), eq("k-rel-1"), any())).thenReturn(List.of(result));

        mockMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", pieceId)
                        .header("Idempotency-Key", "k-rel-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "note": "Urgent customer order" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pieceId").value(pieceId.toString()))
                .andExpect(jsonPath("$.serialNumber").value("SC-1/Flange/001-R1"))
                .andExpect(jsonPath("$.readiedPieceOperationId").value(opId.toString()))
                .andExpect(jsonPath("$.readiedOperationName").value("Cutting"));
    }

    @Test
    void releaseBulk150Returns200WithCountAndPieces() throws Exception {
        UUID scId = UUID.randomUUID();
        List<ReleaseReplacementResult> results = new ArrayList<>(150);
        StringBuilder idsJson = new StringBuilder();
        for (int i = 0; i < 150; i++) {
            UUID pieceId = UUID.randomUUID();
            if (i > 0) idsJson.append(",");
            idsJson.append("\"").append(pieceId).append("\"");
            results.add(new ReleaseReplacementResult(
                    pieceId, scId, "SC-1/Flange/" + i + "-R1", UUID.randomUUID(), "Cutting", PM_ID, NOW, 2L));
        }
        when(releaseService.releaseBulk(any(), eq("k-rel-150"), any())).thenReturn(results);

        mockMvc.perform(post("/api/v1/qc/replacements/release")
                        .header("Idempotency-Key", "k-rel-150")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": [%s], "note": "Batch release" }
                                """.formatted(idsJson)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releasedCount").value(150))
                .andExpect(jsonPath("$.pieces.length()").value(150))
                .andExpect(jsonPath("$.pieces[0].serialNumber").value("SC-1/Flange/0-R1"))
                .andExpect(jsonPath("$.pieces[0].readiedOperationName").value("Cutting"));
    }

    @Test
    void releaseAllowsPmAndAdminWithOverrideButDeniesQcOperatorManagementDesignerAndAdminWithoutOverride()
            throws Exception {
        Method single = ReplacementReleaseController.class.getMethod(
                "releaseSingle", UUID.class, String.class, ReleaseReplacementRequest.class, AuthenticatedUser.class);
        assertEquals("@permissions.has('REPLACEMENT_PIECE_RELEASE')", single.getAnnotation(PreAuthorize.class).value());

        Method bulk = ReplacementReleaseController.class.getMethod(
                "releaseBulk", String.class, BulkReleaseReplacementsRequest.class, AuthenticatedUser.class);
        assertEquals("@permissions.has('REPLACEMENT_PIECE_RELEASE')", bulk.getAnnotation(PreAuthorize.class).value());

        UUID pieceId = UUID.randomUUID();
        ReplacementReleasePort port = mock(ReplacementReleasePort.class);
        PermissionService perms = mock(PermissionService.class);
        AuditService audit = mock(AuditService.class);
        ReplacementReleaseService realSvc = new ReplacementReleaseService(
                port, perms, null, audit, JsonMapper.builder().build(), FIXED_CLOCK);

        MockMvc realMvc = MockMvcBuilders.standaloneSetup(new ReplacementReleaseController(realSvc))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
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
                })
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        when(port.releaseBulk(any(), any(), any())).thenReturn(List.of(new ReleaseReplacementResult(
                pieceId, UUID.randomUUID(), "SC-1/P/1-R1", UUID.randomUUID(), "Cutting", PM_ID, NOW, 2L)));

        // PM -> 200
        when(perms.has("REPLACEMENT_PIECE_RELEASE")).thenReturn(true);
        currentActor = new AuthenticatedUser(PM_ID, "pm@velan.test", List.of("PM"), false);
        realMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", pieceId)
                        .header("Idempotency-Key", "k-pm"))
                .andExpect(status().isOk());

        // ADMIN with override -> 200
        currentActor = new AuthenticatedUser(PM_ID, "admin@velan.test", List.of("ADMIN"), true);
        realMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", pieceId)
                        .header("Idempotency-Key", "k-admin-ov"))
                .andExpect(status().isOk());

        // QC, OPERATOR, MANAGEMENT, DESIGNER, ADMIN without override -> 403
        when(perms.has("REPLACEMENT_PIECE_RELEASE")).thenReturn(false);
        for (String role : List.of("QC", "OPERATOR", "MANAGEMENT", "DESIGNER", "ADMIN")) {
            currentActor = new AuthenticatedUser(PM_ID, role.toLowerCase() + "@velan.test", List.of(role), false);
            realMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", pieceId)
                            .header("Idempotency-Key", "k-" + role))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void missingIdempotencyKeyReturns400() throws Exception {
        ReplacementReleasePort port = mock(ReplacementReleasePort.class);
        PermissionService perms = mock(PermissionService.class);
        when(perms.has("REPLACEMENT_PIECE_RELEASE")).thenReturn(true);
        AuditService audit = mock(AuditService.class);
        ReplacementReleaseService realSvc = new ReplacementReleaseService(
                port, perms, null, audit, JsonMapper.builder().build(), FIXED_CLOCK);

        MockMvc realMvc = MockMvcBuilders.standaloneSetup(new ReplacementReleaseController(realSvc))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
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
                })
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        realMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", UUID.randomUUID()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void idempotencyReplayReturnsSameResponseWithoutSecondRelease() throws Exception {
        UUID pieceId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        ReleaseReplacementResult result = new ReleaseReplacementResult(
                pieceId, scId, "SC-1/Flange/001-R1", opId, "Cutting", PM_ID, NOW, 2L);

        ReplacementReleasePort port = mock(ReplacementReleasePort.class);
        when(port.releaseBulk(any(), any(), any())).thenReturn(List.of(result));
        PermissionService perms = mock(PermissionService.class);
        when(perms.has("REPLACEMENT_PIECE_RELEASE")).thenReturn(true);
        IdempotencyService idempotency = mock(IdempotencyService.class);
        JsonMapper mapper = JsonMapper.builder().build();
        String cachedJson = mapper.writeValueAsString(List.of(result));
        when(idempotency.begin(any(), any()))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(cachedJson));
        AuditService audit = mock(AuditService.class);

        ReplacementReleaseService realSvc = new ReplacementReleaseService(
                port, perms, idempotency, audit, mapper, FIXED_CLOCK);
        MockMvc realMvc = MockMvcBuilders.standaloneSetup(new ReplacementReleaseController(realSvc))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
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
                })
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        realMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", pieceId)
                        .header("Idempotency-Key", "k-replay"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serialNumber").value("SC-1/Flange/001-R1"))
                .andExpect(jsonPath("$.readiedOperationName").value("Cutting"));

        realMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", pieceId)
                        .header("Idempotency-Key", "k-replay"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serialNumber").value("SC-1/Flange/001-R1"))
                .andExpect(jsonPath("$.readiedOperationName").value("Cutting"));

        verify(port, times(1)).releaseBulk(any(), any(), any());
    }

    @Test
    void zeroIdsReturns422() throws Exception {
        mockMvc.perform(post("/api/v1/qc/replacements/release")
                        .header("Idempotency-Key", "k-0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": [] }
                                """))
                .andExpect(status().is(422));
    }

    @Test
    void over150IdsReturns422() throws Exception {
        StringBuilder idsJson = new StringBuilder();
        for (int i = 0; i < 151; i++) {
            if (i > 0) idsJson.append(",");
            idsJson.append("\"").append(UUID.randomUUID()).append("\"");
        }
        mockMvc.perform(post("/api/v1/qc/replacements/release")
                        .header("Idempotency-Key", "k-151")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": [%s] }
                                """.formatted(idsJson)))
                .andExpect(status().is(422));
    }

    @Test
    void duplicateIdsReturns422() throws Exception {
        UUID dup = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/qc/replacements/release")
                        .header("Idempotency-Key", "k-dup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "pieceIds": ["%s", "%s"] }
                                """.formatted(dup, dup)))
                .andExpect(status().is(422));
    }

    @Test
    void noteTooLongReturns422() throws Exception {
        String longNote = "x".repeat(501);
        mockMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", UUID.randomUUID())
                        .header("Idempotency-Key", "k-note")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "note": "%s" }
                                """.formatted(longNote)))
                .andExpect(status().is(422));
    }

    @Test
    void conflict409AndBusinessRule422MappedFromService() throws Exception {
        UUID pieceId = UUID.randomUUID();
        when(releaseService.releaseBulk(any(), eq("k-409"), any()))
                .thenThrow(new ConflictException("Piece not AWAITING_REPLACEMENT_RELEASE"));
        mockMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", pieceId)
                        .header("Idempotency-Key", "k-409"))
                .andExpect(status().isConflict());

        when(releaseService.releaseBulk(any(), eq("k-422"), any()))
                .thenThrow(new BusinessRuleException("Size Card status must be ACTIVE"));
        mockMvc.perform(post("/api/v1/qc/replacements/{pieceId}/release", pieceId)
                        .header("Idempotency-Key", "k-422"))
                .andExpect(status().is(422));
    }
}
