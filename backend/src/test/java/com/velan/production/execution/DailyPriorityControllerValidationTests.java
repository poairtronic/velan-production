package com.velan.production.execution;

import com.velan.production.execution.api.AddDailyPriorityRequest;
import com.velan.production.execution.api.CopyDailyPriorityRequest;
import com.velan.production.execution.api.DailyPriorityController;
import com.velan.production.execution.api.ReassignDailyPriorityRequest;
import com.velan.production.execution.api.ReassignFromInactiveRequest;
import com.velan.production.execution.api.RemoveDailyPriorityRequest;
import com.velan.production.execution.api.ReorderDailyPriorityRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DailyPriorityControllerValidationTests {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void add_request_validates_bounds_and_required_fields() {
        var invalid = new AddDailyPriorityRequest(
                null, null, null, null, 0, 0, "x".repeat(201));
        assertFalse(validator.validate(invalid).isEmpty());

        var valid = new AddDailyPriorityRequest(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                LocalDate.of(2026, 12, 8), 1, 5, "Run first");
        assertTrue(validator.validate(valid).isEmpty());
    }

    @Test
    void reorder_remove_and_copy_requests_validate_constraints() {
        var invalidReorder = new ReorderDailyPriorityRequest(null, null, List.of());
        assertFalse(validator.validate(invalidReorder).isEmpty());

        var invalidRemove = new RemoveDailyPriorityRequest("   ", -1L);
        assertFalse(validator.validate(invalidRemove).isEmpty());

        var invalidCopy = new CopyDailyPriorityRequest(null, null, null, null);
        assertFalse(validator.validate(invalidCopy).isEmpty());

        var invalidReassign = new ReassignDailyPriorityRequest(null, "  ", -1L);
        assertFalse(validator.validate(invalidReassign).isEmpty());

        var invalidBulk = new ReassignFromInactiveRequest(null, null, null, null, "");
        assertFalse(validator.validate(invalidBulk).isEmpty());
    }

    @Test
    void controller_endpoints_enforce_planning_permissions() throws NoSuchMethodException {
        assertPreAuthorize("addEntry", "@permissions.has('PLANNING_MANAGE')",
                AddDailyPriorityRequest.class, com.velan.production.shared.security.AuthenticatedUser.class);
        assertPreAuthorize("reorder", "@permissions.has('PLANNING_MANAGE')",
                ReorderDailyPriorityRequest.class, com.velan.production.shared.security.AuthenticatedUser.class);
        assertPreAuthorize("remove", "@permissions.has('PLANNING_MANAGE')",
                UUID.class, RemoveDailyPriorityRequest.class, com.velan.production.shared.security.AuthenticatedUser.class);
        assertPreAuthorize("copy", "@permissions.has('PLANNING_MANAGE')",
                String.class, CopyDailyPriorityRequest.class, com.velan.production.shared.security.AuthenticatedUser.class);
        assertPreAuthorize("list", "@permissions.has('PLANNING_MANAGE') or @permissions.has('PLANNING_VIEW')",
                LocalDate.class, UUID.class, com.velan.production.shared.security.AuthenticatedUser.class);
        assertPreAuthorize("candidates", "@permissions.has('PLANNING_MANAGE')",
                LocalDate.class, UUID.class);
        assertPreAuthorize("reassign", "@permissions.has('WORK_ASSIGN')",
                UUID.class, ReassignDailyPriorityRequest.class, com.velan.production.shared.security.AuthenticatedUser.class);
        assertPreAuthorize("reassignFromInactive", "@permissions.has('WORK_ASSIGN')",
                ReassignFromInactiveRequest.class, com.velan.production.shared.security.AuthenticatedUser.class);
    }

    private static void assertPreAuthorize(String methodName, String expectedExpr, Class<?>... params)
            throws NoSuchMethodException {
        Method method = DailyPriorityController.class.getMethod(methodName, params);
        PreAuthorize ann = method.getAnnotation(PreAuthorize.class);
        assertNotNull(ann, methodName + " must have @PreAuthorize");
        assertEquals(expectedExpr, ann.value());
    }
}
