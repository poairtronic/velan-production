package com.velan.production.execution;

import com.velan.production.execution.api.WorklistController;
import com.velan.production.shared.security.AuthenticatedUser;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class WorklistControllerSecurityTests {

    @Test
    void worklist_endpoints_enforce_expected_permissions() throws NoSuchMethodException {
        assertPreAuthorize("operatorWorklist",
                "@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE')",
                LocalDate.class, UUID.class, Integer.class, Integer.class, AuthenticatedUser.class);
        assertPreAuthorize("qcWorklist",
                "@permissions.has('QC_MEASUREMENTS_WRITE') or @permissions.has('PLANNING_MANAGE')",
                LocalDate.class, UUID.class, UUID.class, UUID.class, String.class,
                Integer.class, Integer.class, AuthenticatedUser.class);
        assertPreAuthorize("qcSummary",
                "@permissions.has('QC_MEASUREMENTS_WRITE') or @permissions.has('PLANNING_MANAGE')",
                LocalDate.class, AuthenticatedUser.class);
        assertPreAuthorize("sectionBoard",
                "@permissions.has('PLANNING_MANAGE') or @permissions.has('PLANNING_VIEW')",
                LocalDate.class, UUID.class, AuthenticatedUser.class);
        assertPreAuthorize("boardPieces",
                "@permissions.has('PLANNING_MANAGE') or @permissions.has('PLANNING_VIEW')",
                LocalDate.class, UUID.class, UUID.class, String.class, Integer.class, Integer.class, AuthenticatedUser.class);
    }

    private static void assertPreAuthorize(String methodName, String expectedExpr, Class<?>... params)
            throws NoSuchMethodException {
        Method method = WorklistController.class.getMethod(methodName, params);
        PreAuthorize ann = method.getAnnotation(PreAuthorize.class);
        assertNotNull(ann, methodName + " must have @PreAuthorize");
        assertEquals(expectedExpr, ann.value());
    }
}
