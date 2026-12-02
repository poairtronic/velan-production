package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RmAvailableIntakePolicyTests {

    @Test
    void activeAndSubmittedStatusesAreEligibleWhenUnimported() {
        for (String status : List.of(
                "SUBMITTED", "STORES_PENDING", "PARTIALLY_ISSUED", "ISSUED",
                "IN_PRODUCTION", "ADDITIONAL_REQUEST", "COMPLETED", "CLOSED", "ACTIVE")) {
            assertTrue(RmAvailableIntakePolicy.isEligibleForOnDemandImport(status, null), status);
            assertDoesNotThrow(() ->
                    RmAvailableIntakePolicy.validateForOnDemandImport("rm-sc-1", status, null));
        }
    }

    @Test
    void draftRejectedUnknownOrAlreadyImportedAreIneligible() {
        assertFalse(RmAvailableIntakePolicy.isEligibleForOnDemandImport("DRAFT", null));
        assertFalse(RmAvailableIntakePolicy.isEligibleForOnDemandImport("REJECTED", null));
        assertFalse(RmAvailableIntakePolicy.isEligibleForOnDemandImport("MYSTERY", null));
        assertFalse(RmAvailableIntakePolicy.isEligibleForOnDemandImport("IN_PRODUCTION", UUID.randomUUID()));

        assertThrows(BusinessRuleException.class, () ->
                RmAvailableIntakePolicy.validateForOnDemandImport("rm-sc-1", "DRAFT", null));
        assertThrows(BusinessRuleException.class, () ->
                RmAvailableIntakePolicy.validateForOnDemandImport("rm-sc-1", "REJECTED", null));
        assertThrows(ConflictException.class, () ->
                RmAvailableIntakePolicy.validateForOnDemandImport("rm-sc-1", "IN_PRODUCTION", UUID.randomUUID()));
    }
}
