package com.velan.production.order.internal.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RmAttentionFingerprintTests {

    @Test
    void computesDeterministic64CharHexFingerprintTrimmingInputs() {
        String fp1 = RmAttentionFingerprint.compute(
                RmAttentionReasonCode.BLANK_PART_NAME,
                "rm-sc-1",
                "rm-item-1",
                "SC-100",
                "partName blank");
        String fp2 = RmAttentionFingerprint.compute(
                RmAttentionReasonCode.BLANK_PART_NAME,
                "  rm-sc-1 ",
                " rm-item-1 ",
                "SC-100 ",
                " partName blank ");

        assertEquals(64, fp1.length());
        assertTrue(fp1.matches("^[0-9a-f]{64}$"));
        assertEquals(fp1, fp2);
    }

    @Test
    void differsAcrossReasonScItemAndDetailAndHandlesNulls() {
        String base = RmAttentionFingerprint.compute(
                RmAttentionReasonCode.MISSING_RM_SC_ID, null, null, "SC-1", "raw-hash-1");
        String diffDetail = RmAttentionFingerprint.compute(
                RmAttentionReasonCode.MISSING_RM_SC_ID, null, null, "SC-1", "raw-hash-2");
        String diffReason = RmAttentionFingerprint.compute(
                RmAttentionReasonCode.BLANK_SC_NUMBER, null, null, "SC-1", "raw-hash-1");
        String diffItem = RmAttentionFingerprint.compute(
                RmAttentionReasonCode.BLANK_PART_NAME, "rm-sc-1", "item-2", "SC-1", "detail");
        String baseItem = RmAttentionFingerprint.compute(
                RmAttentionReasonCode.BLANK_PART_NAME, "rm-sc-1", "item-1", "SC-1", "detail");

        assertEquals(64, base.length());
        assertNotEquals(base, diffDetail);
        assertNotEquals(base, diffReason);
        assertNotEquals(baseItem, diffItem);
    }
}
