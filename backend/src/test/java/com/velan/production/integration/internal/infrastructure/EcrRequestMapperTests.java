package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrExceptionPayload;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EcrRequestMapperTests {

    @Test
    void mapsRejectionDispositionWithRefPrefixAndWhitelistedFieldsOnly() {
        UUID excId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        var payload = new EcrExceptionPayload(
                excId, "SC-2579", "PO-88219", "Flange", "SC-2579-ARG-001", "CNC Turning",
                "DIMENSION_OUT", "REJECT_AND_RESTART", "Bore oversize +0.18mm",
                2, "John Doe (PM)", "Op 20 Turning", "Machining", null, "Unrecoverable bore");

        Map<String, Object> body = EcrRequestMapper.toRmIntakeBody(payload);

        assertEquals("REJECTION", body.get("type"));
        assertEquals("SC-2579", body.get("scNumber"));
        assertEquals("PO-88219", body.get("poNumber"));
        assertEquals("Flange", body.get("component"));
        assertEquals(2, body.get("quantityAffected"));
        assertEquals("Ref 11111111-2222-3333-4444-555555555555: Bore oversize +0.18mm", body.get("defectDescription"));
        assertEquals("John Doe (PM)", body.get("raisedByName"));
        assertEquals("Op 20 Turning", body.get("stageOfFailure"));
        assertEquals("Machining", body.get("errorType"));
        assertEquals("Unrecoverable bore", body.get("rejectionDescription"));
        assertFalse(body.containsKey("reworkDescription"));
        assertFalse(body.containsKey("productionRef"));
        assertTrue(EcrRequestMapper.WHITELISTED_FIELDS.containsAll(body.keySet()));
    }

    @Test
    void mapsReturnToEarlierOperationAndExtraProcessDispositions() {
        UUID excId = UUID.randomUUID();
        var reworkPayload = new EcrExceptionPayload(
                excId, "SC-100", "PO-100", "Spindle", "SN-1", "Grinding",
                "QC_FAIL", "RETURN_TO_EARLIER_OPERATION", "Chatter marks",
                1, "Alice (PM)", null, null, "Skim cut 0.05mm", null);

        Map<String, Object> reworkBody = EcrRequestMapper.toRmIntakeBody(reworkPayload);
        assertEquals("REWORK", reworkBody.get("type"));
        assertEquals("Ref " + excId + ": Chatter marks", reworkBody.get("defectDescription"));
        assertEquals("Grinding", reworkBody.get("stageOfFailure"));
        assertEquals("Skim cut 0.05mm", reworkBody.get("reworkDescription"));

        var extraPayload = new EcrExceptionPayload(
                excId, "SC-100", "PO-100", "Spindle", "SN-1", "Deburring",
                "QC_FAIL", "EXTRA_PROCESS", "Sharp edge",
                1, "Alice (PM)", null, null, null, null);

        Map<String, Object> extraBody = EcrRequestMapper.toRmIntakeBody(extraPayload);
        assertEquals("REWORK", extraBody.get("type"));
        assertEquals("[ADDITIONAL PROCESS] Ref " + excId + ": Sharp edge", extraBody.get("defectDescription"));
        assertTrue(EcrRequestMapper.WHITELISTED_FIELDS.containsAll(extraBody.keySet()));
    }

    @Test
    void refusesContinueDispositionAndMissingRequiredEcrFields() {
        UUID excId = UUID.randomUUID();
        var continuePayload = new EcrExceptionPayload(
                excId, "SC-100", "PO-100", "Spindle", "SN-1", "Op 10",
                "QC_FAIL", "CONTINUE", "Acceptable concession",
                1, "Alice (PM)", null, null, null, null);

        assertThrows(IllegalArgumentException.class, () -> EcrRequestMapper.toRmIntakeBody(continuePayload));

        // Legacy 8-arg payload without poNumber/raisedByName must be rejected by mapper
        var missingPo = new EcrExceptionPayload(
                excId, "SC-100", "Spindle", "SN-1", "Op 10",
                "QC_FAIL", "REJECT_AND_RESTART", "Scrap");
        assertThrows(IllegalArgumentException.class, () -> EcrRequestMapper.toRmIntakeBody(missingPo));
    }

    @Test
    void truncatesOverlongStringsWithEllipsis() {
        UUID excId = UUID.randomUUID();
        String longSc = "S".repeat(300);
        String longReason = "R".repeat(4500);
        var payload = new EcrExceptionPayload(
                excId, longSc, "PO-1", "Comp", "SN-1", "Op 10",
                "QC_FAIL", "REJECT_AND_RESTART", longReason,
                1, "Alice (PM)", null, null, null, null);

        Map<String, Object> body = EcrRequestMapper.toRmIntakeBody(payload);
        String mappedSc = (String) body.get("scNumber");
        String mappedDesc = (String) body.get("defectDescription");

        assertEquals(EcrRequestMapper.MAX_SHORT_FIELD_LENGTH, mappedSc.length());
        assertTrue(mappedSc.endsWith("..."));
        assertEquals(EcrRequestMapper.MAX_TEXT_FIELD_LENGTH, mappedDesc.length());
        assertTrue(mappedDesc.endsWith("..."));
    }
}
