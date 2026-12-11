package com.velan.production.vendor.internal.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import org.junit.jupiter.api.Test;

class RmDcLineKeyTests {

    @Test
    void usesRmDcIdAndRmItemIdWithFallbackToDcNumberAndProductName() {
        VendorReturnNotice full = new VendorReturnNotice(
                "rm-dc-1", "SDC/1", "rm-sc-1", "SC-1", "rm-line-1",
                "Flange", "V-1", "Vendor", "Heat Treatment", "B1",
                4, 0, VendorDcStatus.NOT_RECEIVED, null);
        assertEquals(new RmDcLineKey("rm-dc-1", "rm-line-1"), RmDcLineKey.from(full));

        VendorReturnNotice fallback = new VendorReturnNotice(
                null, "SDC/2", null, "SC-2", null,
                "Spindle", "V-1", "Vendor", "Grinding", null,
                2, 2, VendorDcStatus.RECEIVED, null);
        assertEquals(new RmDcLineKey("SDC/2", "Spindle"), RmDcLineKey.from(fallback));
    }

    @Test
    void normalizesProductAndProcessNamesOnRmDcLine() {
        VendorReturnNotice notice = new VendorReturnNotice(
                "rm-dc-1", "SDC/1", "rm-sc-1", "SC-1", "rm-line-1",
                "  Flange  Ring ", "V-1", "Vendor", " Heat  Treatment ", null,
                4, 1, VendorDcStatus.PARTIAL, null);
        RmDcLine line = RmDcLine.from(notice, "hash-1");
        assertEquals("flangering", line.normalizedProductName());
        assertEquals("heattreatment", line.normalizedProcessName());
        assertEquals("hash-1", line.payloadHash());
    }

    @Test
    void rejectsBlankKeys() {
        assertThrows(IllegalArgumentException.class, () -> new RmDcLineKey(" ", "line"));
        assertThrows(IllegalArgumentException.class, () -> new RmDcLineKey("dc", " "));
    }
}
