package com.velan.production.order.internal.domain;

import com.velan.production.shared.error.BusinessRuleException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PieceSerialFormatterTests {

    @Test
    void formatsWithThreeDigitZeroPadding() {
        assertEquals("SC-001/Valve Body hm/001", PieceSerialFormatter.format("SC-001", "Valve Body hm", 1));
        assertEquals("SC-001/Valve Body hm/012", PieceSerialFormatter.format("SC-001", "Valve Body hm", 12));
        assertEquals("SC-001/Valve Body hm/150", PieceSerialFormatter.format("SC-001", "Valve Body hm", 150));
    }

    @Test
    void trimsScNumberAndProductName() {
        assertEquals("SC-002/Flange/005", PieceSerialFormatter.format("  SC-002 ", " Flange  ", 5));
    }

    @Test
    void acceptsMaxLengthScNumberAndProductNameAt150Boundary() {
        String sc64 = "S".repeat(64);
        String prod150 = "P".repeat(150);
        String formatted = PieceSerialFormatter.format(sc64, prod150, 150);
        assertEquals(219, formatted.length());
        assertEquals(sc64 + "/" + prod150 + "/150", formatted);
    }

    @Test
    void rejectsSerialNoOutside1To150() {
        assertThrows(IllegalArgumentException.class, () -> PieceSerialFormatter.format("SC-001", "Flange", 0));
        assertThrows(IllegalArgumentException.class, () -> PieceSerialFormatter.format("SC-001", "Flange", -1));
        assertThrows(IllegalArgumentException.class, () -> PieceSerialFormatter.format("SC-001", "Flange", 151));
    }

    @Test
    void rejectsBlankInputsAndLengthOver255() {
        assertThrows(IllegalArgumentException.class, () -> PieceSerialFormatter.format(null, "Flange", 1));
        assertThrows(IllegalArgumentException.class, () -> PieceSerialFormatter.format("   ", "Flange", 1));
        assertThrows(IllegalArgumentException.class, () -> PieceSerialFormatter.format("SC-001", null, 1));
        assertThrows(IllegalArgumentException.class, () -> PieceSerialFormatter.format("SC-001", "   ", 1));
        String tooLongSc = "S".repeat(100);
        String tooLongProduct = "P".repeat(155);
        assertThrows(IllegalArgumentException.class, () -> PieceSerialFormatter.format(tooLongSc, tooLongProduct, 1));
    }

    @Test
    void formatsReplacementFromPlainLabelAndStripsExistingSuffix() {
        assertEquals("SC-001/Flange/005-R1", PieceSerialFormatter.formatReplacement("SC-001/Flange/005", 1));
        assertEquals("SC-001/Flange/005-R2", PieceSerialFormatter.formatReplacement("SC-001/Flange/005-R1", 2));
        assertEquals("SC-001/Flange/005-R3", PieceSerialFormatter.formatReplacement("SC-001/Flange/005-R2", 3));
        assertEquals("SC-001/Flange/005-R2", PieceSerialFormatter.formatReplacement("  SC-001/Flange/005  ", 2));
    }

    @Test
    void rejectsReplacementLabelOver255OrInvalidInputs() {
        String maxBase = "S".repeat(253);
        assertThrows(BusinessRuleException.class, () -> PieceSerialFormatter.formatReplacement(maxBase, 1));
        assertThrows(BusinessRuleException.class, () -> PieceSerialFormatter.formatReplacement("SC-001/Flange/005", 0));
        assertThrows(BusinessRuleException.class, () -> PieceSerialFormatter.formatReplacement("   ", 1));
        assertThrows(BusinessRuleException.class, () -> PieceSerialFormatter.formatReplacement(null, 1));
    }
}
