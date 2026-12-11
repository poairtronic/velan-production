package com.velan.production.vendor.api;

import com.velan.production.vendor.api.VendorDcController;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Part 35.7c Step 1: Parameterized role matrix & idempotency contract tests
 * for the 6 RM vendor DC attention POST endpoints.
 */
class RmVendorDcAttentionControllerTests {

    @ParameterizedTest
    @CsvSource({
            "pickStep, PM, true",
            "pickStep, QC, false",
            "pickStep, OPERATOR, false",
            "pickStep, DESIGNER, false",
            "pickStep, MANAGEMENT, false",
            "pickStep, ADMIN_NO_OVERRIDE, false",
            "pickStep, ADMIN_WITH_OVERRIDE, true",
            "splitSet, PM, true",
            "splitSet, QC, false",
            "splitSet, OPERATOR, false",
            "splitSet, DESIGNER, false",
            "splitSet, MANAGEMENT, false",
            "splitSet, ADMIN_NO_OVERRIDE, false",
            "splitSet, ADMIN_WITH_OVERRIDE, true",
            "importPreCutover, PM, true",
            "importPreCutover, QC, false",
            "importPreCutover, OPERATOR, false",
            "importPreCutover, DESIGNER, false",
            "importPreCutover, MANAGEMENT, false",
            "importPreCutover, ADMIN_NO_OVERRIDE, false",
            "importPreCutover, ADMIN_WITH_OVERRIDE, true",
            "linkSc, PM, true",
            "linkSc, QC, false",
            "linkSc, OPERATOR, false",
            "linkSc, DESIGNER, false",
            "linkSc, MANAGEMENT, false",
            "linkSc, ADMIN_NO_OVERRIDE, false",
            "linkSc, ADMIN_WITH_OVERRIDE, true",
            "dismissAttention, PM, true",
            "dismissAttention, QC, false",
            "dismissAttention, OPERATOR, false",
            "dismissAttention, DESIGNER, false",
            "dismissAttention, MANAGEMENT, false",
            "dismissAttention, ADMIN_NO_OVERRIDE, false",
            "dismissAttention, ADMIN_WITH_OVERRIDE, true",
            "reEvaluateAttention, PM, true",
            "reEvaluateAttention, QC, false",
            "reEvaluateAttention, OPERATOR, false",
            "reEvaluateAttention, DESIGNER, false",
            "reEvaluateAttention, MANAGEMENT, false",
            "reEvaluateAttention, ADMIN_NO_OVERRIDE, true",
            "reEvaluateAttention, ADMIN_WITH_OVERRIDE, true"
    })
    void roleMatrixMatchesQ35GAndQ35H(String methodName, String caller, boolean expectedAllowed) {
        Method target = findControllerMethod(methodName);
        PreAuthorize preAuth = target.getAnnotation(PreAuthorize.class);
        assertNotNull(preAuth);
        Set<String> perms = permissionsFor(caller);

        boolean actualAllowed = preAuth.value().contains("INTEGRATION_SYNC_MANAGE")
                ? perms.contains("VENDOR_DC_MANAGE") || perms.contains("INTEGRATION_SYNC_MANAGE")
                : perms.contains("VENDOR_DC_MANAGE");

        assertEquals(expectedAllowed, actualAllowed, "Mismatch for " + methodName + " as " + caller);
    }

    @ParameterizedTest
    @CsvSource({
            "pickStep",
            "splitSet",
            "importPreCutover",
            "linkSc",
            "dismissAttention",
            "reEvaluateAttention"
    })
    void allSixAttentionEndpointsDeclareIdempotencyKeyHeader(String methodName) {
        Method target = findControllerMethod(methodName);
        boolean hasIdempotencyParam = java.util.Arrays.stream(target.getParameters())
                .anyMatch(p -> {
                    var ann = p.getAnnotation(org.springframework.web.bind.annotation.RequestHeader.class);
                    return ann != null && "Idempotency-Key".equals(ann.value());
                });
        assertEquals(true, hasIdempotencyParam, "Missing @RequestHeader Idempotency-Key on " + methodName);
    }

    private static Method findControllerMethod(String name) {
        for (Method m : VendorDcController.class.getMethods()) {
            if (m.getName().equals(name)) {
                return m;
            }
        }
        throw new IllegalArgumentException("Method not found: " + name);
    }

    private static Set<String> permissionsFor(String caller) {
        return switch (caller) {
            case "PM", "ADMIN_WITH_OVERRIDE" -> Set.of("VENDOR_DC_MANAGE");
            case "ADMIN_NO_OVERRIDE" -> Set.of("INTEGRATION_SYNC_MANAGE");
            default -> Set.of("VIEW_APP_DATA");
        };
    }
}
