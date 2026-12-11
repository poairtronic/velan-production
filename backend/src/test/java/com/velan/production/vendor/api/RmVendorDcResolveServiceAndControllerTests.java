package com.velan.production.vendor.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.vendor.internal.application.RmVendorDcResolveService;
import com.velan.production.vendor.internal.application.VendorDcReadService;
import com.velan.production.vendor.internal.application.VendorDcService;
import com.velan.production.vendor.internal.application.VendorReturnTagService;
import com.velan.production.vendor.internal.domain.RmDcLineResolver;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ProductCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ResolutionContext;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ScCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.StepCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.VendorCandidate;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.AttentionItemPayload;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.RmTrackerInsert;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

class RmVendorDcResolveServiceAndControllerTests {

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    private static final UUID SC_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID PROD_HM_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID PROD_LM_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID STEP_HM_ID = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID STEP_LM_ID = UUID.fromString("30000000-0000-0000-0000-000000000002");
    private static final UUID VEND_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");

    private RmVendorDcConsumerRepository repo;
    private RmVendorDcConsumerPort consumerPort;
    private RmVendorDcResolveService resolveService;
    private MockMvc mockMvc;
    private AuthenticatedUser actor;

    @BeforeEach
    void setUp() {
        repo = mock(RmVendorDcConsumerRepository.class);
        consumerPort = mock(RmVendorDcConsumerPort.class);
        AuditService audit = mock(AuditService.class);
        resolveService = new RmVendorDcResolveService(
                repo, consumerPort, new RmDcLineResolver(), audit, null, Clock.fixed(NOW, ZoneOffset.UTC));
        actor = new AuthenticatedUser(UUID.randomUUID(), "pm@velan.local", List.of("PM"), false);

        VendorDcController controller = new VendorDcController(
                mock(VendorDcService.class),
                mock(VendorReturnTagService.class),
                mock(VendorDcReadService.class),
                new ObjectProvider<>() {
                    @Override public RmVendorDcResolveService getObject(Object... args) { return resolveService; }
                    @Override public RmVendorDcResolveService getIfAvailable() { return resolveService; }
                    @Override public RmVendorDcResolveService getIfUnique() { return resolveService; }
                    @Override public RmVendorDcResolveService getObject() { return resolveService; }
                });

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.getParameterType().equals(AuthenticatedUser.class);
                    }

                    @Override
                    public Object resolveArgument(
                            MethodParameter parameter,
                            ModelAndViewContainer mavContainer,
                            NativeWebRequest webRequest,
                            WebDataBinderFactory binderFactory) {
                        return actor;
                    }
                })
                .build();
    }

    @Test
    void verifyPreAuthorizePermissionsOnResolveEndpoints() throws Exception {
        assertHasPreAuthorize("pickStep", UUID.class, String.class, VendorDcDtos.PickStepRequest.class, AuthenticatedUser.class,
                "@permissions.has('VENDOR_DC_MANAGE')");
        assertHasPreAuthorize("splitSet", UUID.class, String.class, VendorDcDtos.SplitSetRequest.class, AuthenticatedUser.class,
                "@permissions.has('VENDOR_DC_MANAGE')");
        assertHasPreAuthorize("importPreCutover", UUID.class, String.class, AuthenticatedUser.class,
                "@permissions.has('VENDOR_DC_MANAGE')");
        assertHasPreAuthorize("linkSc", UUID.class, String.class, VendorDcDtos.LinkScRequest.class, AuthenticatedUser.class,
                "@permissions.has('VENDOR_DC_MANAGE')");
        assertHasPreAuthorize("dismissAttention", UUID.class, String.class, VendorDcDtos.DismissAttentionRequest.class, AuthenticatedUser.class,
                "@permissions.has('VENDOR_DC_MANAGE')");
        assertHasPreAuthorize("reEvaluateAttention", UUID.class, String.class, AuthenticatedUser.class,
                "@permissions.has('VENDOR_DC_MANAGE') or @permissions.has('INTEGRATION_SYNC_MANAGE')");
    }

    @Test
    void splitSetCreatesTwoTrackerRowsAndResolvesAttention() throws Exception {
        UUID attId = UUID.randomUUID();
        String detailJson = """
                {
                  "rmDcId": "rm-dc-202",
                  "rmDcLineKey": "rm-dc-line-202-1",
                  "dcNumber": "SDC/2026/0202",
                  "rmScId": "rm-sc-2580",
                  "sizeCardNo": "SC-2580",
                  "productName": "SRG",
                  "vendorCode": "VEND-HT-01",
                  "vendorName": "Precision Heat Treaters",
                  "processName": "Heat Treatment",
                  "dispatchedQuantity": 10,
                  "receivedQuantity": 4,
                  "returnStatus": "PARTIAL"
                }
                """;
        when(repo.findAttentionById(attId)).thenReturn(Optional.of(new AttentionItemPayload(
                attId, "RM_DC_SET_SPLIT_REQUIRED", "OPEN", "rm-sc-2580", "SC-2580", detailJson)));
        when(repo.loadBatchResolutionContext(any(), any())).thenReturn(new ResolutionContext(
                List.of(new ScCandidate(SC_ID, "rm-sc-2580", "SC-2580", false)),
                List.of(
                        new ProductCandidate(PROD_HM_ID, SC_ID, "SRG hm", 10),
                        new ProductCandidate(PROD_LM_ID, SC_ID, "SRG lm", 10)),
                List.of(
                        new StepCandidate(STEP_HM_ID, PROD_HM_ID, "Heat Treatment", true, 0),
                        new StepCandidate(STEP_LM_ID, PROD_LM_ID, "Heat Treatment", true, 0)),
                List.of(new VendorCandidate(VEND_ID, "VEND-HT-01", "Precision Heat Treaters")),
                List.of()));

        mockMvc.perform(post("/api/v1/vendor-dcs/attention/{id}/split-set", attId)
                        .header("Idempotency-Key", "idem-split-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "hmQty": 6, "lmQty": 4 }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolved").value(true))
                .andExpect(jsonPath("$.createdTrackerIds.length()").value(2));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RmTrackerInsert>> cap = ArgumentCaptor.forClass(List.class);
        verify(repo).insertRmTrackersBatch(cap.capture());
        assertEquals(2, cap.getValue().size());
        assertEquals(6, cap.getValue().get(0).quantitySent());
        assertEquals(4, cap.getValue().get(1).quantitySent());
    }

    @Test
    void dismissValidatesNoteLengthAndReEvaluateDelegates() throws Exception {
        UUID attId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/vendor-dcs/attention/{id}/dismiss", attId)
                        .header("Idempotency-Key", "idem-dismiss-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "note": "too short" }
                                """))
                .andExpect(status().isUnprocessableContent());

        when(consumerPort.reEvaluateAttentionItem(attId, actor.userId())).thenReturn(true);
        mockMvc.perform(post("/api/v1/vendor-dcs/attention/{id}/re-evaluate", attId)
                        .header("Idempotency-Key", "idem-reeval-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolved").value(true));
    }

    private static void assertHasPreAuthorize(
            String methodName, Class<?> p1, Class<?> p2, Class<?> p3, String expectedExpr) throws Exception {
        Method m = VendorDcController.class.getMethod(methodName, p1, p2, p3);
        PreAuthorize ann = m.getAnnotation(PreAuthorize.class);
        assertNotNull(ann);
        assertEquals(expectedExpr, ann.value());
    }

    private static void assertHasPreAuthorize(
            String methodName, Class<?> p1, Class<?> p2, Class<?> p3, Class<?> p4, String expectedExpr) throws Exception {
        Method m = VendorDcController.class.getMethod(methodName, p1, p2, p3, p4);
        PreAuthorize ann = m.getAnnotation(PreAuthorize.class);
        assertNotNull(ann);
        assertEquals(expectedExpr, ann.value());
    }
}
