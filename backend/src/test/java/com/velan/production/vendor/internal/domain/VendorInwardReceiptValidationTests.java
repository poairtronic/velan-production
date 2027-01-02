package com.velan.production.vendor.internal.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.shared.error.ValidationException;
import com.velan.production.vendor.internal.domain.InwardCommand.InwardReceiptItemInput;
import com.velan.production.vendor.internal.domain.InwardCommand.InwardReceiptMetadata;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VendorInwardReceiptValidationTests {

    private final UUID dcId = UUID.randomUUID();
    private final UUID pieceId = UUID.randomUUID();
    private final LocalDate today = LocalDate.now();

    @Test
    void validGoodReceiptWithoutRemarksPasses() {
        InwardReceiptMetadata meta = new InwardReceiptMetadata(
                "CH-2027-001", today, InwardReceiptCondition.GOOD, null, "GATE-12", List.of());
        assertDoesNotThrow(() -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 1, List.of(pieceId), meta)));
    }

    @Test
    void blankChallanNumberThrowsValidationException() {
        InwardReceiptMetadata meta = new InwardReceiptMetadata(
                "   ", today, InwardReceiptCondition.GOOD, null, null, null);
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 1, List.of(pieceId), meta)));
    }

    @Test
    void futureReceivedDateThrowsValidationException() {
        InwardReceiptMetadata meta = new InwardReceiptMetadata(
                "CH-2027-002", today.plusDays(1), InwardReceiptCondition.GOOD, null, null, null);
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 1, List.of(pieceId), meta)));
    }

    @Test
    void damagedWithoutRemarksThrowsValidationException() {
        InwardReceiptMetadata meta = new InwardReceiptMetadata(
                "CH-2027-003", today, InwardReceiptCondition.DAMAGED, "short", null, null);
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 1, List.of(pieceId), meta)));
    }

    @Test
    void damagedWithSufficientRemarksPasses() {
        InwardReceiptMetadata meta = new InwardReceiptMetadata(
                "CH-2027-004", today, InwardReceiptCondition.DAMAGED, "Dent observed on outer rim", null, null);
        assertDoesNotThrow(() -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 1, List.of(pieceId), meta)));
    }

    @Test
    void pieceOverrideIncompleteWithoutRemarksThrowsValidationException() {
        InwardReceiptMetadata meta = new InwardReceiptMetadata(
                "CH-2027-005",
                today,
                InwardReceiptCondition.GOOD,
                null,
                null,
                List.of(new InwardReceiptItemInput(pieceId, InwardReceiptCondition.INCOMPLETE, "short")));
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 1, List.of(pieceId), meta)));
    }

    @Test
    void carrierRefTooLongThrowsValidationException() {
        InwardReceiptMetadata meta = new InwardReceiptMetadata(
                "CH-2027-006", today, InwardReceiptCondition.GOOD, null, "X".repeat(101), null);
        assertThrows(ValidationException.class, () -> VendorDcValidator.validateInward(
                new InwardCommand(dcId, 1, List.of(pieceId), meta)));
    }
}
