package com.velan.production.vendor.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.velan.production.quality.api.VendorReturnQcPort;
import com.velan.production.quality.api.VendorReturnQcResult;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.api.VendorDcDtos.InwardCandidatesResponse;
import com.velan.production.vendor.api.VendorDcDtos.ProductVendorStatusResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorAttentionResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcDetailResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcPageResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcSummaryRow;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.application.VendorDcReadService;
import com.velan.production.vendor.internal.application.VendorDcService;
import com.velan.production.vendor.internal.application.VendorReturnTagService;
import com.velan.production.vendor.internal.domain.VendorDcReadRepository;
import com.velan.production.vendor.internal.domain.VendorDcRepository;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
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

class VendorDcControllerTests {

    enum WriteEndpoint {
        CREATE, SHORT_CLOSE, INWARD
    }

    enum ReadEndpoint {
        LIST, DETAIL, INWARD_CANDIDATES, PRODUCT_VENDOR_STATUS, ATTENTION
    }

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String VALID_REASON = "Vendor unable to complete remaining qty";

    private VendorDcRepository dcRepository;
    private VendorDcReadRepository readRepository;
    private VendorReturnQcPort vendorReturnQcPort;
    private IdempotencyService idempotencyService;
    private PermissionRepository permissionRepository;
    private MockMvc mockMvc;
    private AuthenticatedUser currentActor;
    private JsonMapper jsonMapper;

    @BeforeEach
    void setUp() {
        dcRepository = mock(VendorDcRepository.class);
        readRepository = mock(VendorDcReadRepository.class);
        vendorReturnQcPort = mock(VendorReturnQcPort.class);
        idempotencyService = mock(IdempotencyService.class);
        permissionRepository = mock(PermissionRepository.class);
        jsonMapper = JsonMapper.builder().build();

        PermissionService permissionService = new PermissionService(permissionRepository);
        setActor(UUID.randomUUID(), "pm@velan.test", "PM", Map.of(),
                Set.of("VENDOR_DC_MANAGE", "VENDOR_RETURN_TAG", "VENDOR_TRACKING_VIEW"));

        VendorDcService dcService = new VendorDcService(
                dcRepository, mock(AuditService.class), permissionService,
                idempotencyService, jsonMapper, false, FIXED_CLOCK);
        VendorReturnTagService tagService = new VendorReturnTagService(
                dcRepository, vendorReturnQcPort, mock(AuditService.class), permissionService,
                idempotencyService, jsonMapper, FIXED_CLOCK);
        VendorDcReadService readService = new VendorDcReadService(readRepository, permissionService);

        HandlerMethodArgumentResolver authResolver = new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return AuthenticatedUser.class.isAssignableFrom(parameter.getParameterType());
            }

            @Override
            public Object resolveArgument(
                    MethodParameter p, ModelAndViewContainer m, NativeWebRequest w, WebDataBinderFactory b) {
                return currentActor;
            }
        };

        mockMvc = MockMvcBuilders.standaloneSetup(new VendorDcController(dcService, tagService, readService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(authResolver)
                .build();
    }

    @ParameterizedTest
    @EnumSource(WriteEndpoint.class)
    void writeAuthorizedRolesReturn200(WriteEndpoint ep) throws Exception {
        stubWriteSuccess();
        if (ep == WriteEndpoint.INWARD) {
            setActor(UUID.randomUUID(), "qc@velan.test", "QC", Map.of(), Set.of("VENDOR_RETURN_TAG"));
        } else {
            setActor(UUID.randomUUID(), "pm@velan.test", "PM", Map.of(), Set.of("VENDOR_DC_MANAGE"));
        }
        mockMvc.perform(buildWriteRequest(ep, "idem-" + ep, validWriteBody(ep)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dcNumber").value("DC-1001"));
    }

    @ParameterizedTest
    @EnumSource(WriteEndpoint.class)
    void writeUnauthorizedRolesReturn403(WriteEndpoint ep) throws Exception {
        String[] deniedRoles = ep == WriteEndpoint.INWARD
                ? new String[] { "OPERATOR", "DESIGNER", "MANAGEMENT" }
                : new String[] { "OPERATOR", "QC", "DESIGNER", "MANAGEMENT" };
        for (String role : deniedRoles) {
            setActor(UUID.randomUUID(), role.toLowerCase() + "@velan.test", role, Map.of(), Set.of());
            mockMvc.perform(buildWriteRequest(ep, "idem-" + role, validWriteBody(ep)))
                    .andExpect(status().isForbidden());
        }
    }

    @ParameterizedTest
    @EnumSource(WriteEndpoint.class)
    void writeAdminWithoutOverrideReturns403AndWithAllowReturns200(WriteEndpoint ep) throws Exception {
        stubWriteSuccess();
        setActor(UUID.randomUUID(), "admin@velan.test", "ADMIN", Map.of(), Set.of());
        mockMvc.perform(buildWriteRequest(ep, "idem-adm-no", validWriteBody(ep)))
                .andExpect(status().isForbidden());

        String requiredPerm = ep == WriteEndpoint.INWARD ? "VENDOR_RETURN_TAG" : "VENDOR_DC_MANAGE";
        setActor(UUID.randomUUID(), "admin@velan.test", "ADMIN", Map.of(requiredPerm, "ALLOW"), Set.of());
        mockMvc.perform(buildWriteRequest(ep, "idem-adm-yes", validWriteBody(ep)))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @EnumSource(WriteEndpoint.class)
    void writeMissingIdempotencyKeyReturns422(WriteEndpoint ep) throws Exception {
        mockMvc.perform(buildWriteRequest(ep, null, validWriteBody(ep)))
                .andExpect(status().is(422));
    }

    @ParameterizedTest
    @EnumSource(WriteEndpoint.class)
    void writeIdempotentReplayInvokesRepositoryOnce(WriteEndpoint ep) throws Exception {
        VendorDcTracker result = sampleTracker(VendorDcStatus.OPEN);
        when(dcRepository.create(any(), any(), any())).thenReturn(result);
        when(dcRepository.close(any(), any(), any(), any(), any())).thenReturn(sampleTracker(VendorDcStatus.SHORT_CLOSED));
        when(dcRepository.tagReturningOps(any(), any(), any(), any()))
                .thenReturn(new VendorDcRepository.TagResult(sampleTracker(VendorDcStatus.RECEIVED), List.of(UUID.randomUUID())));
        when(vendorReturnQcPort.markReturned(any(), anyString(), any(), any()))
                .thenReturn(new VendorReturnQcResult(1, List.of()));

        String serialized = jsonMapper.writeValueAsString(result);
        when(idempotencyService.begin(anyString(), anyString()))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(serialized));

        String body = validWriteBody(ep);
        mockMvc.perform(buildWriteRequest(ep, "idem-replay", body)).andExpect(status().isOk());
        mockMvc.perform(buildWriteRequest(ep, "idem-replay", body)).andExpect(status().isOk());

        switch (ep) {
            case CREATE -> verify(dcRepository, times(1)).create(any(), any(), any());
            case SHORT_CLOSE -> verify(dcRepository, times(1)).close(any(), any(), any(), any(), any());
            case INWARD -> verify(dcRepository, times(1)).tagReturningOps(any(), any(), any(), any());
        }
    }

    @ParameterizedTest
    @EnumSource(WriteEndpoint.class)
    void writeSameKeyDifferentBodyReturns409(WriteEndpoint ep) throws Exception {
        when(idempotencyService.begin(anyString(), anyString()))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Idempotency conflict"));
        mockMvc.perform(buildWriteRequest(ep, "idem-conflict", validWriteBody(ep)))
                .andExpect(status().isConflict());
    }

    @ParameterizedTest
    @EnumSource(WriteEndpoint.class)
    void writeValidationFailureReturns422(WriteEndpoint ep) throws Exception {
        String invalidBody = switch (ep) {
            case CREATE -> """
                    {"scId":"%s","scProductId":"%s","snapshotStepId":"%s","vendorId":"%s","dcNumber":"DC-1","quantitySent":0}
                    """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            case SHORT_CLOSE -> "{\"reason\":\"short\"}";
            case INWARD -> jsonMapper.writeValueAsString(Map.of(
                    "pieceIds", IntStream.range(0, 151).mapToObj(i -> UUID.randomUUID()).toList()));
        };
        mockMvc.perform(buildWriteRequest(ep, "idem-422", invalidBody))
                .andExpect(status().is(422));
    }

    @ParameterizedTest
    @EnumSource(WriteEndpoint.class)
    void writeServiceConflictAndBusinessRulePropagateAsProblemDetail(WriteEndpoint ep) throws Exception {
        when(dcRepository.create(any(), any(), any()))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Capacity exceeded"));
        when(dcRepository.close(any(), any(), any(), any(), any()))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Already closed"));
        when(dcRepository.tagReturningOps(any(), any(), any(), any()))
                .thenThrow(new ConflictException(ErrorCode.ERR_CONFLICT, "Over quantity"));

        mockMvc.perform(buildWriteRequest(ep, "idem-svc-409", validWriteBody(ep)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        org.mockito.Mockito.reset(dcRepository);
        when(dcRepository.create(any(), any(), any()))
                .thenThrow(new BusinessRuleException("SC not active"));
        when(dcRepository.close(any(), any(), any(), any(), any()))
                .thenThrow(new BusinessRuleException("Rule violation"));
        when(dcRepository.tagReturningOps(any(), any(), any(), any()))
                .thenThrow(new BusinessRuleException("RM DC blocked"));

        mockMvc.perform(buildWriteRequest(ep, "idem-svc-422", validWriteBody(ep)))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.status").value(422));
    }

    @ParameterizedTest
    @EnumSource(ReadEndpoint.class)
    void readPermissionMatrixEnforced(ReadEndpoint ep) throws Exception {
        stubReadSuccess();
        setActor(UUID.randomUUID(), "pm@velan.test", "PM", Map.of(),
                Set.of("VENDOR_TRACKING_VIEW", "VENDOR_RETURN_TAG"));
        mockMvc.perform(buildReadRequest(ep)).andExpect(status().isOk());

        setActor(UUID.randomUUID(), "qc@velan.test", "QC", Map.of(),
                Set.of("VENDOR_TRACKING_VIEW", "VENDOR_RETURN_TAG"));
        mockMvc.perform(buildReadRequest(ep)).andExpect(status().isOk());

        setActor(UUID.randomUUID(), "op@velan.test", "OPERATOR", Map.of(), Set.of());
        mockMvc.perform(buildReadRequest(ep)).andExpect(status().isForbidden());

        setActor(UUID.randomUUID(), "admin@velan.test", "ADMIN", Map.of(), Set.of());
        mockMvc.perform(buildReadRequest(ep)).andExpect(status().isForbidden());

        String perm = ep == ReadEndpoint.INWARD_CANDIDATES ? "VENDOR_RETURN_TAG" : "VENDOR_TRACKING_VIEW";
        setActor(UUID.randomUUID(), "admin@velan.test", "ADMIN", Map.of(perm, "ALLOW"), Set.of());
        mockMvc.perform(buildReadRequest(ep)).andExpect(status().isOk());
    }

    @Test
    void allControllerMethodsCarryPreAuthorizePermission() throws Exception {
        for (Method m : VendorDcController.class.getDeclaredMethods()) {
            if (m.isSynthetic() || java.lang.reflect.Modifier.isPrivate(m.getModifiers())) {
                continue;
            }
            PreAuthorize pa = m.getAnnotation(PreAuthorize.class);
            assertNotNull(pa, "Missing @PreAuthorize on " + m.getName());
            boolean allowed = pa.value().startsWith("@permissions.has('VENDOR_")
                    || ("reEvaluateAttention".equals(m.getName())
                            && pa.value().equals("@permissions.has('INTEGRATION_SYNC_MANAGE')"));
            assertEquals(true, allowed, "Unexpected @PreAuthorize on " + m.getName() + ": " + pa.value());
        }
    }

    private void stubWriteSuccess() {
        VendorDcTracker t = sampleTracker(VendorDcStatus.OPEN);
        when(dcRepository.create(any(), any(), any())).thenReturn(t);
        when(dcRepository.close(any(), any(), any(), any(), any())).thenReturn(t);
        when(dcRepository.tagReturningOps(any(), any(), any(), any()))
                .thenReturn(new VendorDcRepository.TagResult(t, List.of(UUID.randomUUID())));
        when(vendorReturnQcPort.markReturned(any(), anyString(), any(), any()))
                .thenReturn(new VendorReturnQcResult(1, List.of()));
    }

    private void stubReadSuccess() {
        UUID id = UUID.randomUUID();
        VendorDcSummaryRow row = new VendorDcSummaryRow(
                id, "DC-1001", UUID.randomUUID(), "Acme Plating",
                UUID.randomUUID(), "SC-100", UUID.randomUUID(), "Bracket",
                UUID.randomUUID(), "Zinc Plating", 5, 2, 3,
                VendorDcStatus.PARTIAL, VendorDcSource.MANUAL,
                null, null, null, NOW, NOW);
        when(readRepository.listVendorDcs(any(), any(), any(), any(), any(), any(Integer.class), any(Integer.class)))
                .thenReturn(new VendorDcPageResponse(List.of(row), 0, 20, 1, 1));
        when(readRepository.getVendorDcDetail(any()))
                .thenReturn(new VendorDcDetailResponse(row, List.of()));
        when(readRepository.getInwardCandidates(any()))
                .thenReturn(new InwardCandidatesResponse(id, 3, List.of()));
        when(readRepository.getProductVendorStatus(any()))
                .thenReturn(new ProductVendorStatusResponse(id, List.of()));
        when(readRepository.getVendorAttention())
                .thenReturn(new VendorAttentionResponse(List.of()));
    }

    private MockHttpServletRequestBuilder buildWriteRequest(WriteEndpoint ep, String key, String body) {
        UUID dcId = UUID.randomUUID();
        String path = switch (ep) {
            case CREATE -> "/api/v1/vendor-dcs";
            case SHORT_CLOSE -> "/api/v1/vendor-dcs/" + dcId + "/short-close";
            case INWARD -> "/api/v1/vendor-dcs/" + dcId + "/inward";
        };
        MockHttpServletRequestBuilder req = post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (key != null) {
            req.header("Idempotency-Key", key);
        }
        return req;
    }

    private MockHttpServletRequestBuilder buildReadRequest(ReadEndpoint ep) {
        UUID id = UUID.randomUUID();
        return switch (ep) {
            case LIST -> get("/api/v1/vendor-dcs");
            case DETAIL -> get("/api/v1/vendor-dcs/" + id);
            case INWARD_CANDIDATES -> get("/api/v1/vendor-dcs/" + id + "/inward-candidates");
            case PRODUCT_VENDOR_STATUS -> get("/api/v1/sc-products/" + id + "/vendor-status");
            case ATTENTION -> get("/api/v1/vendor-dcs/attention");
        };
    }

    private String validWriteBody(WriteEndpoint ep) throws Exception {
        return switch (ep) {
            case CREATE -> """
                    {"scId":"%s","scProductId":"%s","snapshotStepId":"%s","vendorId":"%s","dcNumber":"DC-1001","quantitySent":4}
                    """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
            case SHORT_CLOSE -> "{\"reason\":\"" + VALID_REASON + "\"}";
            case INWARD -> jsonMapper.writeValueAsString(Map.of("pieceIds", List.of(UUID.randomUUID())));
        };
    }

    private VendorDcTracker sampleTracker(VendorDcStatus status) {
        return new VendorDcTracker(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "DC-1001", 4, status == VendorDcStatus.RECEIVED ? 4 : 1,
                status, VendorDcSource.MANUAL, null, null, null, null, NOW, NOW);
    }

    private void setActor(
            UUID userId,
            String email,
            String role,
            Map<String, String> overrides,
            Set<String> rolePermissions) {
        currentActor = new AuthenticatedUser(userId, email, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(currentActor, null, List.of()));
        when(permissionRepository.isUserActive(userId)).thenReturn(true);
        when(permissionRepository.findRolePermissions(userId)).thenReturn(rolePermissions);
        when(permissionRepository.findUserOverrides(userId)).thenReturn(overrides);
    }
}
